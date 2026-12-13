/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * JNI bridge between com.itsmatin.marionette.android.vnc.VncClient and LibVNCClient.
 * Phase 1: create and free a client, and report the library version. No connection yet.
 */
#include <jni.h>
#include <stdint.h>
#include <rfb/rfbclient.h>

JNIEXPORT jstring JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeVersion(JNIEnv *env, jclass clazz) {
    (void)clazz;
    /* A compile-time ASCII constant, so it is valid Modified UTF-8. */
    return (*env)->NewStringUTF(env, LIBVNCSERVER_VERSION);
}

JNIEXPORT jlong JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeCreate(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    /* 8 bits a sample, 3 samples, 4 bytes a pixel: the 32-bit format the app will draw. */
    rfbClient *client = rfbGetClient(8, 3, 4);
    return (jlong)(intptr_t)client;
}

JNIEXPORT void JNICALL
Java_com_itsmatin_marionette_android_vnc_VncClient_nativeDestroy(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env;
    (void)clazz;
    rfbClient *client = (rfbClient *)(intptr_t)handle;
    if (client) rfbClientCleanup(client);
}
