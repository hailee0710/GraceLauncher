package com.galaxyrio.gracelauncher.platform

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.RemoteException
import android.util.Log
import android.view.WindowManager
import com.galaxyrio.gracelauncher.data.WindowOverlayAction
import com.google.android.libraries.launcherclient.ILauncherOverlay
import com.google.android.libraries.launcherclient.ILauncherOverlayCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class FeedConnectionState { Disabled, NoProvider, Connecting, Connected, Incompatible, Failed }

data class FeedOverlayState(
    val connection: FeedConnectionState = FeedConnectionState.Disabled,
    val providerPackage: String? = null,
    /** Last status code reported by the provider over the overlay callback. */
    val overlayStatus: Int = 0,
)

/**
 * Launcher side of the undocumented Launcher3 overlay protocol. The provider owns the
 * feed UI in a panel window; this client only binds to its service, hands over our window
 * token and relays the swipe progress. No network access is involved on our side.
 */
class FeedOverlayClient(context: Context) {
    private val _state = MutableStateFlow(FeedOverlayState())
    val state: StateFlow<FeedOverlayState> = _state.asStateFlow()

    /** The provider settled itself (for example after back inside the feed). */
    var onOverlayScrollChanged: ((Float) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private var activity: Activity? = null
    private var overlay: ILauncherOverlay? = null
    private var bound = false
    private var windowAttached = false
    private var apiVersion = 1
    private var activityState = 0

    private val callback = object : ILauncherOverlayCallback.Stub() {
        override fun overlayScrollChanged(progress: Float) {
            // AIDL callbacks arrive on a binder thread; Compose pager state belongs to main.
            mainHandler.post { onOverlayScrollChanged?.invoke(progress) }
        }

        override fun overlayStatusChanged(status: Int) {
            _state.value = _state.value.copy(overlayStatus = status)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            Log.d(Tag, "onServiceConnected ${name.flattenToShortString()} descriptor=${service.interfaceDescriptor}")
            val connected = ILauncherOverlay.Stub.asInterface(service)
            if (connected == null) {
                _state.value = _state.value.copy(connection = FeedConnectionState.Incompatible)
                return
            }
            overlay = connected
            _state.value = _state.value.copy(connection = FeedConnectionState.Connected, providerPackage = name.packageName)
            attachWindow()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            Log.d(Tag, "onServiceDisconnected ${name.flattenToShortString()}")
            overlay = null
            windowAttached = false
            _state.value = _state.value.copy(connection = FeedConnectionState.Connecting)
        }
    }

    fun connect(activity: Activity, providerPackage: String?) {
        disconnect()
        this.activity = activity
        val available = providers(activity)
        val target = providerPackage?.takeIf { it in available } ?: available.firstOrNull()
        if (target == null) {
            _state.value = FeedOverlayState(FeedConnectionState.NoProvider)
            return
        }
        val intent = serviceIntent(activity, target)
        apiVersion = apiVersion(activity, intent)
        val connected = runCatching {
            activity.bindService(intent, connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        }.getOrDefault(false)
        bound = connected
        Log.d(Tag, "connect provider=$target api=$apiVersion bound=$connected")
        _state.value = FeedOverlayState(if (connected) FeedConnectionState.Connecting else FeedConnectionState.Failed, target)
    }

    fun disconnect() {
        val current = overlay
        if (current != null && windowAttached) {
            try {
                current.windowDetached(activity?.isChangingConfigurations == true)
            } catch (_: RemoteException) {
            }
        }
        if (bound) runCatching { activity?.unbindService(connection) }
        bound = false
        overlay = null
        windowAttached = false
        activity = null
        activityState = 0
        _state.value = FeedOverlayState()
    }

    fun setActivityState(state: Int) {
        activityState = state
        val current = overlay ?: return
        if (!windowAttached) return
        try {
            if (apiVersion >= 4) current.setActivityState(state)
            else if (state and ResumedFlag != 0) current.onResume()
            else current.onPause()
        } catch (_: RemoteException) {
        }
    }

    fun startScroll() = call { it.startScroll() }

    fun scroll(progress: Float) = call { it.onScroll(progress.coerceIn(0f, 1f)) }

    fun endScroll() = call { it.endScroll() }

    fun open() = call { it.openOverlay(0) }

    fun close() = call { it.closeOverlay(0) }

    private inline fun call(block: (ILauncherOverlay) -> Unit) {
        val current = overlay ?: return
        if (!windowAttached) return
        try {
            block(current)
        } catch (_: RemoteException) {
        }
    }

    private fun attachWindow() {
        val current = overlay ?: return
        val activity = activity ?: return
        val attributes = activity.window?.attributes ?: return
        Log.d(Tag, "attachWindow api=$apiVersion token=${attributes.token}")
        try {
            if (apiVersion < 3) {
                current.windowAttached(attributes, callback, ClientOptions)
                Log.d(Tag, "windowAttached sent")
            } else {
                current.windowAttached2(windowBundle(activity, attributes), callback)
                Log.d(Tag, "windowAttached2 sent")
            }
            windowAttached = true
            setActivityState(activityState)
        } catch (error: RemoteException) {
            Log.w(Tag, "attachWindow failed api=$apiVersion", error)
        }
    }

    /** Keeps the panel tied to our window token; providers read different Bundle keys. */
    private fun windowBundle(activity: Activity, attributes: WindowManager.LayoutParams): Bundle = Bundle().apply {
        putParcelable("layout_params", attributes)
        putParcelable("configuration", activity.resources.configuration)
        putInt("client_options", ClientOptions)
        val token = activity.window?.decorView?.windowToken ?: attributes.token
        if (token != null) {
            putBinder("window", token)
            putBinder("window_on_top_of", token)
            putBinder("window_token", token)
        }
    }

    companion object {
        private const val Tag = "GraceFeed"
        /** Feature bits Launcher3 sends with the overlay intent. */
        private const val ClientOptions = 1 or 2 or 4 or 8
        private const val ResumedFlag = 2

        fun providers(context: Context): List<String> = runCatching {
            context.packageManager.queryIntentServices(
                Intent(WindowOverlayAction).setData(Uri.parse("app://${context.packageName}")),
                PackageManager.GET_META_DATA,
            ).mapNotNull { it.serviceInfo?.packageName }.distinct().sorted()
        }.getOrDefault(emptyList())

        private fun serviceIntent(context: Context, packageName: String): Intent =
            Intent(WindowOverlayAction).setPackage(packageName).setData(
                Uri.parse("app://${context.packageName}:${Process.myUid()}").buildUpon()
                    .appendQueryParameter("v", "7").appendQueryParameter("cv", "9").build(),
            )

        private fun apiVersion(context: Context, intent: Intent): Int = runCatching {
            context.packageManager.resolveService(intent, PackageManager.GET_META_DATA)
                ?.serviceInfo?.metaData?.getInt("service.api.version", 1)
        }.getOrNull() ?: 1
    }
}
