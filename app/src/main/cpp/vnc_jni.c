/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * JNI bridge between com.itsmatin.marionette.android.vnc.VncClient and LibVNCClient.
 *
 * Rules that keep this file small:
 * - One client is used from one Java thread only (the session thread). Every call into
 *   LibVNCClient happens inside a JNI call from that thread, so the JNIEnv of the current call is
 *   kept in the session and used by the callbacks. No thread is ever attached here.
 * - Kotlin opens the TCP socket and passes a file descriptor we own. LibVNCClient closes it.
 * - Text from the server (clipboard, desktop name, reasons) goes to Kotlin as byte[], never as a
 *   Java string: it is not Modified UTF-8, and CheckJNI would abort.
 * - Passwords are never logged. They arrive as byte[] and are wiped after use.
 */
#include <android/bitmap.h>
#include <jni.h>
#include <poll.h>
#include <pthread.h>
#include <errno.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <rfb/rfbclient.h>

/* Why a connect failed, as LibVNCClient or the server said. Same numbers as VncClient.Failure. */
enum {
    FAILURE_OTHER = 0,
    FAILURE_REFUSED = 1,
    FAILURE_REJECTED = 2,
    FAILURE_TOO_MANY_ATTEMPTS = 3,
    FAILURE_UNSUPPORTED_AUTHENTICATION = 4,
    FAILURE_PASSWORD_NEEDED = 5,
};

typedef struct {
    JNIEnv *env;          /* The current JNI call's env; valid only during that call. */
    jobject owner;        /* Global ref to the Kotlin VncClient. */
    jobject bitmap;       /* Global ref to the Bitmap that shows the framebuffer. */
    uint8_t *framebuffer; /* Owned here: LibVNCClient never frees it. */
    char *password;       /* VNC password for this connect, or NULL. Wiped after use. */
    int dirty_left, dirty_top, dirty_right, dirty_bottom;
} session;

static char session_tag;
static jmethodID on_resize, on_frame, on_clipboard, on_cursor;
static pthread_mutex_t methods_lock = PTHREAD_MUTEX_INITIALIZER;
static int methods_ready;

/* The same ceiling as the Apple rung (AppleEngine.MAXIMUM_FRAMEBUFFER_BYTES): RFB allows
   65535 x 65535, which no device can hold. */
#define MAXIMUM_FRAMEBUFFER_BYTES ((size_t)96 * 1024 * 1024)

/* LibVNCClient reports why a handshake failed only through its process-wide log hooks. Its format
   strings are matched (they are LibVNCClient's own literals), and the result is kept per thread,
   because each client runs on a thread of its own. Ported from the iOS app's shim. */
static _Thread_local int last_failure;
static _Thread_local int refused_before_authentication;
static _Thread_local int server_major, server_minor;
static _Thread_local int server_closed;
static _Thread_local char last_reason[512];
static _Thread_local char last_error[512];

static void keep_line(char *buffer, size_t size, const char *format, va_list arguments) {
    vsnprintf(buffer, size, format, arguments);
    size_t length = strlen(buffer);
    while (length > 0 && (buffer[length - 1] == '\n' || buffer[length - 1] == '\r')) buffer[--length] = '\0';
}

static void log_info(const char *format, ...) {
    va_list arguments;
    va_start(arguments, format);
    if (strcmp(format, "VNC server supports protocol version %d.%d (viewer %d.%d)\n") == 0) {
        server_major = va_arg(arguments, int);
        server_minor = va_arg(arguments, int);
    } else if (strcmp(format, "VNC server closed connection\n") == 0) {
        server_closed = 1;
    } else if (strcmp(format, "List of security types is ZERO, expecting an error to follow\n") == 0) {
        refused_before_authentication = 1;
    } else if (strcmp(format, "Selected Security Scheme %d\n") == 0) {
        /* RFB 3.3 turns a client away with security type 0, then a reason. */
        if (va_arg(arguments, int) == rfbConnFailed) refused_before_authentication = 1;
    } else if (strcmp(format, "VNC connection failed: %s\n") == 0) {
        const char *reason = va_arg(arguments, const char *);
        snprintf(last_reason, sizeof(last_reason), "%s", reason ? reason : "");
        last_failure = refused_before_authentication ? FAILURE_REFUSED : FAILURE_REJECTED;
    } else if (strcmp(format, "VNC authentication failed\n") == 0) {
        last_failure = FAILURE_REJECTED;
    } else if (strcmp(format, "VNC authentication failed - too many tries\n") == 0) {
        last_failure = FAILURE_TOO_MANY_ATTEMPTS;
    } else if (strncmp(format, "Unknown authentication scheme from VNC server", 45) == 0
               || strncmp(format, "Unknown sub authentication scheme from VNC server", 49) == 0) {
        last_failure = FAILURE_UNSUPPORTED_AUTHENTICATION;
        keep_line(last_error, sizeof(last_error), format, arguments);
    } else if (strncmp(format, "Rect too large", 14) == 0 || strncmp(format, "Unknown", 7) == 0) {
        keep_line(last_error, sizeof(last_error), format, arguments);
    }
    va_end(arguments);
}

static void log_error(const char *format, ...) {
    va_list arguments;
    va_start(arguments, format);
    keep_line(last_error, sizeof(last_error), format, arguments);
    va_end(arguments);
}

static pthread_once_t log_once = PTHREAD_ONCE_INIT;

static void install_log_hooks(void) {
    rfbClientLog = log_info;
    rfbClientErr = log_error;
}

static session *session_of(rfbClient *client) {
    return (session *)rfbClientGetClientData(client, &session_tag);
}

static jbyteArray to_bytes(JNIEnv *env, const char *data, size_t length) {
    jbyteArray array = (*env)->NewByteArray(env, (jsize)length);
    if (array && length > 0) (*env)->SetByteArrayRegion(env, array, 0, (jsize)length, (const jbyte *)data);
    return array;
}

static void wipe(char *text) {
    if (!text) return;
    volatile char *p = text;
    while (*p) *p++ = '\0';
    free(text);
}

/* --- LibVNCClient callbacks; all run inside a JNI call on the session thread. --- */

/* A new desktop size: a fresh framebuffer here, and a fresh Bitmap from Kotlin. The old ones stay
   until both new ones exist, so a failure leaves nothing half replaced. A server that asks for too
   much, or a Bitmap that cannot be made, ends the connection instead of the app. */
static rfbBool on_malloc_framebuffer(rfbClient *client) {
    session *s = session_of(client);
    JNIEnv *env = s->env;
    size_t width = client->width > 0 ? (size_t)client->width : 1;
    size_t height = client->height > 0 ? (size_t)client->height : 1;
    if (width * height * 4 > MAXIMUM_FRAMEBUFFER_BYTES) {
        snprintf(last_error, sizeof(last_error), "The screen is too large (%zu x %zu).", width, height);
        return FALSE;
    }
    uint8_t *framebuffer = calloc(width * height, 4);
    if (!framebuffer) {
        snprintf(last_error, sizeof(last_error), "Out of memory for a %zu x %zu screen.", width, height);
        return FALSE;
    }
    jobject bitmap = (*env)->CallObjectMethod(env, s->owner, on_resize, (jint)width, (jint)height);
    if ((*env)->ExceptionCheck(env)) {
        /* A pending exception would escape this call and end the app (OutOfMemoryError). */
        (*env)->ExceptionClear(env);
        bitmap = NULL;
    }
    if (!bitmap) {
        free(framebuffer);
        snprintf(last_error, sizeof(last_error), "No memory for a %zu x %zu screen.", width, height);
        return FALSE;
    }
    free(s->framebuffer);
    s->framebuffer = framebuffer;
    client->frameBuffer = framebuffer;
    if (s->bitmap) (*env)->DeleteGlobalRef(env, s->bitmap);
    s->bitmap = (*env)->NewGlobalRef(env, bitmap);
    (*env)->DeleteLocalRef(env, bitmap);
    s->dirty_left = s->dirty_top = 0;
    s->dirty_right = (int)width;
    s->dirty_bottom = (int)height;
    return TRUE;
}

static void on_update(rfbClient *client, int x, int y, int w, int h) {
    session *s = session_of(client);
    if (s->dirty_right <= s->dirty_left) {
        s->dirty_left = x;
        s->dirty_top = y;
        s->dirty_right = x + w;
        s->dirty_bottom = y + h;
        return;
    }
    if (x < s->dirty_left) s->dirty_left = x;
    if (y < s->dirty_top) s->dirty_top = y;
    if (x + w > s->dirty_right) s->dirty_right = x + w;
    if (y + h > s->dirty_bottom) s->dirty_bottom = y + h;
}

/* The update is complete: copy the changed area into the Bitmap, opaque, and tell Kotlin when a
   pixel changed. An update that changes nothing (the answer to a one-pixel probe, most often)
   does not make Kotlin copy the whole screen. The framebuffer is R, G, B, X in memory
   (LibVNCClient's default 32-bit format on a little-endian CPU), which is the Bitmap's RGBA_8888
   apart from the alpha byte. */
static void on_finished(rfbClient *client) {
    session *s = session_of(client);
    JNIEnv *env = s->env;
    AndroidBitmapInfo info;
    void *pixels = NULL;
    int changed = 0;
    if (!s->bitmap || !s->framebuffer || s->dirty_right <= s->dirty_left) return;
    if (AndroidBitmap_getInfo(env, s->bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return;
    int left = s->dirty_left < 0 ? 0 : s->dirty_left;
    int top = s->dirty_top < 0 ? 0 : s->dirty_top;
    int right = s->dirty_right > (int)info.width ? (int)info.width : s->dirty_right;
    int bottom = s->dirty_bottom > (int)info.height ? (int)info.height : s->dirty_bottom;
    if (right > client->width) right = client->width;
    if (bottom > client->height) bottom = client->height;
    if (right > left && bottom > top && AndroidBitmap_lockPixels(env, s->bitmap, &pixels) == ANDROID_BITMAP_RESULT_SUCCESS) {
        for (int row = top; row < bottom; row++) {
            const uint32_t *from = (const uint32_t *)s->framebuffer + (size_t)row * (size_t)client->width + left;
            uint32_t *to = (uint32_t *)((uint8_t *)pixels + (size_t)row * info.stride) + left;
            for (int column = 0; column < right - left; column++) {
                uint32_t pixel = from[column] | 0xff000000u;
                if (to[column] != pixel) {
                    to[column] = pixel;
                    changed = 1;
                }
            }
        }
        AndroidBitmap_unlockPixels(env, s->bitmap);
    }
    s->dirty_left = s->dirty_top = s->dirty_right = s->dirty_bottom = 0;
    if (!changed) return;
    (*env)->CallVoidMethod(env, s->owner, on_frame);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

/* LibVNCClient frees (and wipes) what this returns. NULL means "no password": the connect fails
   and Kotlin asks the person for one. */
static char *on_password(rfbClient *client) {
    session *s = session_of(client);
    char *password = s->password;
    s->password = NULL;
    if (!password || !*password) {
        free(password);
        last_failure = FAILURE_PASSWORD_NEEDED;
        return NULL;
    }
    return password;
}

/* Classic ServerCutText. It should be Latin-1, but many servers send UTF-8; Kotlin decides. */
static void on_cut_text(rfbClient *client, const char *text, int length) {
    session *s = session_of(client);
    JNIEnv *env = s->env;
    if (!text || length <= 0) return;
    jbyteArray bytes = to_bytes(env, text, (size_t)length);
    if (!bytes) return;
    (*env)->CallVoidMethod(env, s->owner, on_clipboard, bytes);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    (*env)->DeleteLocalRef(env, bytes);
}

/* A new pointer shape (RichCursor or XCursor), in client->rcSource in the framebuffer's format
   (R, G, B, X in memory) with a mask of one byte a pixel in client->rcMask. Handed to Kotlin as
   Android colours: opaque where the mask is set, clear elsewhere. */
static void on_cursor_shape(rfbClient *client, int xhot, int yhot, int width, int height, int bytes_per_pixel) {
    session *s = session_of(client);
    JNIEnv *env = s->env;
    if (!client->rcSource || !client->rcMask || bytes_per_pixel != 4 || width <= 0 || height <= 0) return;
    jsize count = (jsize)width * (jsize)height;
    jint *argb = malloc((size_t)count * sizeof(jint));
    if (!argb) return;
    const uint32_t *source = (const uint32_t *)client->rcSource;
    for (jsize i = 0; i < count; i++) {
        uint32_t v = source[i];
        argb[i] = client->rcMask[i]
            ? (jint)(0xff000000u | ((v & 0xffu) << 16) | (v & 0xff00u) | ((v >> 16) & 0xffu))
            : 0;
    }
    jintArray pixels = (*env)->NewIntArray(env, count);
    if (pixels) {
        (*env)->SetIntArrayRegion(env, pixels, 0, count, argb);
        (*env)->CallVoidMethod(env, s->owner, on_cursor, pixels, (jint)width, (jint)height, (jint)xhot, (jint)yhot);
        (*env)->DeleteLocalRef(env, pixels);
    }
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    free(argb);
}

static void free_session(JNIEnv *env, session *s) {
    if (!s) return;
    if (s->owner) (*env)->DeleteGlobalRef(env, s->owner);
    if (s->bitmap) (*env)->DeleteGlobalRef(env, s->bitmap);
    free(s->framebuffer);
    wipe(s->password);
    free(s);
}

static rfbClient *client_of(jlong handle) {
    return (rfbClient *)(intptr_t)handle;
}

/* Looks up the Kotlin callbacks once. Two sessions can start at the same time (a reconnect while
   the old thread is still in its handshake), so the lookup is under a lock, and the IDs are read
   only after it says they are all there. */
static int resolve_methods(JNIEnv *env, jobject owner) {
    pthread_mutex_lock(&methods_lock);
    if (!methods_ready) {
        jclass owner_class = (*env)->GetObjectClass(env, owner);
        on_resize = (*env)->GetMethodID(env, owner_class, "onResize", "(II)Landroid/graphics/Bitmap;");
        on_frame = on_resize ? (*env)->GetMethodID(env, owner_class, "onFrame", "()V") : NULL;
        on_clipboard = on_frame ? (*env)->GetMethodID(env, owner_class, "onClipboard", "([B)V") : NULL;
        on_cursor = on_clipboard ? (*env)->GetMethodID(env, owner_class, "onCursor", "([IIIII)V") : NULL;
        (*env)->DeleteLocalRef(env, owner_class);
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        methods_ready = on_resize && on_frame && on_clipboard && on_cursor;
    }
    int ready = methods_ready;
    pthread_mutex_unlock(&methods_lock);
    return ready;
}

/* Runs LibVNCClient code that may call back, with this call's env in place. */
#define WITH_ENV(client, env) session_of(client)->env = (env)

/* --- JNI entry points --- */

JNIEXPORT jstring JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeVersion(JNIEnv *env, jclass clazz) {
    (void)clazz;
    /* A compile-time ASCII constant, so it is valid Modified UTF-8. */
    return (*env)->NewStringUTF(env, LIBVNCSERVER_VERSION);
}

/*
 * Runs the RFB handshake on a connected socket `fd`, which this call takes over. Returns a handle,
 * or 0 when the handshake failed (then nativeLastFailure says why, and there is nothing to free).
 */
JNIEXPORT jlong JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeConnect(JNIEnv *env, jobject thiz, jint fd, jbyteArray password) {
    pthread_once(&log_once, install_log_hooks);
    last_failure = FAILURE_OTHER;
    refused_before_authentication = 0;
    server_major = server_minor = 0;
    server_closed = 0;
    last_reason[0] = last_error[0] = '\0';

    if (!resolve_methods(env, thiz)) {
        close(fd);
        return 0;
    }

    session *s = calloc(1, sizeof(session));
    /* 8 bits a sample, 3 samples, 4 bytes a pixel: R, G, B, X in memory. */
    rfbClient *client = s ? rfbGetClient(8, 3, 4) : NULL;
    if (!client) {
        free(s);
        close(fd);
        return 0;
    }
    s->env = env;
    s->owner = (*env)->NewGlobalRef(env, thiz);
    if (password) {
        jsize length = (*env)->GetArrayLength(env, password);
        s->password = calloc((size_t)length + 1, 1);
        if (s->password) (*env)->GetByteArrayRegion(env, password, 0, length, (jbyte *)s->password);
    }
    rfbClientSetClientData(client, &session_tag, s);

    /* Only None and VNC Authentication. Without this LibVNCClient would pick Apple's DH login or
       MSLogon, which need OpenSSL and fail here (see README.md). GetCredential stays unset. */
    static const uint32_t schemes[] = {rfbNoAuth, rfbVncAuth};
    SetClientAuthSchemes(client, schemes, 2);

    client->MallocFrameBuffer = on_malloc_framebuffer;
    client->GotFrameBufferUpdate = on_update;
    client->FinishedFrameBufferUpdate = on_finished;
    client->GetPassword = on_password;
    /* Classic cut text only. Setting GotXCutTextUTF8 would ask for the extended clipboard, of
       which LibVNCClient handles only Provide: servers that send Notify would never deliver. */
    client->GotXCutText = on_cut_text;
    client->canHandleNewFBSize = TRUE;
    client->appData.shareDesktop = TRUE;
    /* The pointer's shape comes apart from the picture, so the app draws it where the pointer is
       without waiting for the server, and knows when there is none to draw (docs/UX.md item 13). */
    client->GotCursorShape = on_cursor_shape;
    client->appData.useRemoteCursor = TRUE;
    client->appData.encodingsString = "copyrect zrle zlib hextile raw";
    /* "Listening" is how LibVNCClient is told the socket is already connected. */
    client->sock = fd;
    client->listenSpecified = TRUE;

    /* rfbInitClient frees the client (and closes the socket) when it fails. */
    if (!rfbInitClient(client, NULL, NULL)) {
        free_session(env, s);
        return 0;
    }
    wipe(s->password);
    s->password = NULL;
    last_error[0] = '\0';
    return (jlong)(intptr_t)client;
}

/* Why this thread's last nativeConnect failed: a FAILURE_* code. */
JNIEXPORT jint JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeLastFailure(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return last_failure;
}

/* The server's own words for the last failure, or LibVNCClient's last error when it sent none. */
JNIEXPORT jbyteArray JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeLastReason(JNIEnv *env, jclass clazz) {
    (void)clazz;
    const char *text = last_reason[0] ? last_reason : last_error;
    return to_bytes(env, text, strlen(text));
}

/* The protocol version the server announced, as major * 1000 + minor (Apple's server: 3889). */
JNIEXPORT jint JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeServerVersion(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return server_major * 1000 + server_minor;
}

JNIEXPORT jbyteArray JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeDesktopName(JNIEnv *env, jclass clazz, jlong handle) {
    (void)clazz;
    const char *name = client_of(handle)->desktopName;
    return to_bytes(env, name ? name : "", name ? strlen(name) : 0);
}

/* Waits up to `timeout_ms` for server data. Returns 1 when there is some, 0 on timeout, -1 on error. */
JNIEXPORT jint JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeWait(JNIEnv *env, jclass clazz, jlong handle, jint timeout_ms) {
    (void)env;
    (void)clazz;
    rfbClient *client = client_of(handle);
    /* Bytes LibVNCClient has already read ahead do not show up in poll(). */
    if (client->buffered > 0) return 1;
    /* poll(), not LibVNCClient's WaitForMessage: its select() aborts the app (FORTIFY) for a
       descriptor at or above FD_SETSIZE, 1024. Its own reads call WaitForMessage only after
       EAGAIN, which this blocking socket without a receive timeout never returns. */
    struct pollfd fds = {.fd = client->sock, .events = POLLIN};
    int ready = poll(&fds, 1, timeout_ms);
    if (ready < 0) {
        if (errno == EINTR) return 0;
        snprintf(last_error, sizeof(last_error), "read (%s)", strerror(errno));
        return -1;
    }
    return ready > 0 ? 1 : 0;
}

/* Handles one server message. Returns false when the connection is over. */
JNIEXPORT jboolean JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeProcess(JNIEnv *env, jclass clazz, jlong handle) {
    (void)clazz;
    rfbClient *client = client_of(handle);
    WITH_ENV(client, env);
    return HandleRFBServerMessage(client) ? JNI_TRUE : JNI_FALSE;
}

/* Whether the server closed the connection on this thread's session (rather than a read failing). */
JNIEXPORT jboolean JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeServerClosed(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return server_closed ? JNI_TRUE : JNI_FALSE;
}

/* The last error LibVNCClient reported on this thread, for a session that ended. */
JNIEXPORT jbyteArray JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeLastError(JNIEnv *env, jclass clazz) {
    (void)clazz;
    return to_bytes(env, last_error, strlen(last_error));
}

JNIEXPORT jboolean JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeSendKey(JNIEnv *env, jclass clazz, jlong handle, jint keysym, jboolean down) {
    (void)env;
    (void)clazz;
    return SendKeyEvent(client_of(handle), (uint32_t)keysym, down ? TRUE : FALSE) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeSendPointer(JNIEnv *env, jclass clazz, jlong handle, jint x, jint y, jint buttons) {
    (void)env;
    (void)clazz;
    return SendPointerEvent(client_of(handle), x, y, buttons) ? JNI_TRUE : JNI_FALSE;
}

/* Asks for one pixel, not incrementally: the server must answer even when nothing changed, so
   the answer shows the link is alive and how long a round trip takes. */
JNIEXPORT jboolean JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeRequestPixel(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env;
    (void)clazz;
    return SendFramebufferUpdateRequest(client_of(handle), 0, 0, 1, 1, FALSE) ? JNI_TRUE : JNI_FALSE;
}

/* Classic ClientCutText: `latin1` is already Latin-1 (Kotlin replaces what it cannot carry). */
JNIEXPORT jboolean JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeSendClipboard(JNIEnv *env, jclass clazz, jlong handle, jbyteArray latin1) {
    (void)clazz;
    jsize length = (*env)->GetArrayLength(env, latin1);
    char *text = malloc((size_t)length + 1);
    if (!text) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, latin1, 0, length, (jbyte *)text);
    rfbBool sent = SendClientCutText(client_of(handle), text, length);
    free(text);
    return sent ? JNI_TRUE : JNI_FALSE;
}

/* Ends the session: closes the socket and frees everything. */
JNIEXPORT void JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeDestroy(JNIEnv *env, jclass clazz, jlong handle) {
    (void)clazz;
    rfbClient *client = client_of(handle);
    session *s = session_of(client);
    client->frameBuffer = NULL;
    rfbClientCleanup(client);
    free_session(env, s);
}
