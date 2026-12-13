package com.itsmatin.marionette.android.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Android 17's local network permission. An app that targets API 37 (this one does) may not
 * reach the local network on an Android 17 device without it: not by TCP to a computer at home,
 * and not by mDNS to find one. Older Android versions grant it with INTERNET, so nothing is asked
 * there. See https://developer.android.com/privacy-and-security/local-network-permission.
 */
object LocalNetwork {
    /** `Manifest.permission.ACCESS_LOCAL_NETWORK`, spelled out: the constant is new in API 37. */
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    private const val FIRST_ENFORCING_SDK = 37

    fun isGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < FIRST_ENFORCING_SDK ||
            context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** This app's page in the system settings, where the person can turn the permission on. */
    fun openAppSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** The permission as a screen sees it. [isGranted] is checked again whenever the screen resumes. */
@Stable
class LocalNetworkPermissionState internal constructor(granted: Boolean, private val asked: MutableState<Boolean>) {
    internal var launch: () -> Unit = {}

    var isGranted by mutableStateOf(granted)
        internal set

    /**
     * The system has answered at least once in this screen's life, which goes on while another
     * screen is on top of it.
     */
    var wasAsked: Boolean
        get() = asked.value
        internal set(value) {
            asked.value = value
        }

    fun request() = launch()
}

/** [onResult] is called after the system dialog closes, with whether access is now allowed. */
@Composable
fun rememberLocalNetworkPermission(onResult: (Boolean) -> Unit = {}): LocalNetworkPermissionState {
    val context = LocalContext.current
    val asked = rememberSaveable { mutableStateOf(false) }
    val state = remember { LocalNetworkPermissionState(LocalNetwork.isGranted(context), asked) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        state.isGranted = granted
        state.wasAsked = true
        onResult(granted)
    }
    SideEffect { state.launch = { launcher.launch(LocalNetwork.PERMISSION) } }
    // Back from the system settings, the answer may have changed.
    LifecycleResumeEffect(Unit) {
        state.isGranted = LocalNetwork.isGranted(context)
        onPauseOrDispose {}
    }
    return state
}
