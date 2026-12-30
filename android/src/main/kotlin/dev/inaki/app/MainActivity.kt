package dev.inaki.app

import kotlinx.coroutines.flow.combine
import dev.inaki.core.devicetools.DeviceTool
import android.content.pm.PackageManager
import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.inaki.app.data.share.sharedContent
import dev.inaki.app.devicetools.DeviceToolsService
import dev.inaki.app.notifications.ChatToOpen
import dev.inaki.app.notifications.chatToOpen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import dev.inaki.app.ui.InakiApp
import dev.inaki.app.ui.Loading
import dev.inaki.app.ui.lock.AutoPrompt
import dev.inaki.app.ui.lock.hideFromRecents
import dev.inaki.app.ui.lock.LockGate
import dev.inaki.app.ui.lock.LockPromptModel
import dev.inaki.app.ui.lock.PromptRequests
import dev.inaki.app.ui.lock.UnlockRoute
import dev.inaki.app.ui.lock.unlockRoute
import dev.inaki.app.ui.secret.SecretNoticeHost
import dev.inaki.app.ui.settings.LockControl
import dev.inaki.app.ui.share.SharedContent
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.app.ui.theme.InakiTheme
import kotlinx.coroutines.launch

// A FragmentActivity: BiometricPrompt needs one.
class MainActivity : FragmentActivity() {
    /** What another app shared with this one (S12), until it is handed to a chat or dismissed. */
    private var share by mutableStateOf<SharedContent?>(null)

    /** The chat a tapped message notification asks to open, until it is opened. */
    private var chatToOpen by mutableStateOf<ChatToOpen?>(null)

    /** Built in onCreate, so a prompt that outlives a rotation still reaches this screen. */
    private lateinit var prompt: BiometricPrompt

    /** Kept across a rotation only: after the process is gone, a new lock asks by itself again. */
    private lateinit var autoPrompt: AutoPrompt
    private lateinit var requests: PromptRequests

    /** The agent whose "Share with operators" waits on the device lock; kept across a rotation. */
    private var shareTarget: AgentKey? = null

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(dev.inaki.app.ui.settings.AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Recreated (rotation): the share is read again unless it was already handled.
        if (savedInstanceState?.getBoolean(SHARE_HANDLED) != true) share = sharedContent(intent, contentResolver)
        if (savedInstanceState == null) chatToOpen = chatToOpen(intent)
        val app = application as InakiApplication
        val graph = app.graph
        prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), promptCallback)
        autoPrompt = ViewModelProvider(this)[LockPromptModel::class.java].autoPrompt
        shareTarget = savedInstanceState?.let { state ->
            val server = state.getString(SHARE_SERVER)
            val agent = state.getString(SHARE_AGENT)
            if (server != null && agent != null) AgentKey(server, agent) else null
        }
        requests = PromptRequests(
            enableRequested = savedInstanceState?.getBoolean(ENABLE_REQUESTED) == true,
            isLocked = { app.lock.locked.value },
            unlock = app.lock::unlocked,
            enable = { app.appScope.launch { app.lockSettings.setEnabled(true) } },
            shareRequested = savedInstanceState?.getBoolean(SHARE_REQUESTED) == true,
            share = {
                val key = shareTarget
                shareTarget = null
                if (key != null) app.appScope.launch { graph.await().agentToolGrants.update(key) { it.copy(sharedWithOperators = true) } }
            },
        )
        lifecycleScope.launch { app.lock.locked.collect { if (!it) autoPrompt.unlocked() } }
        // With the lock on, the recent apps list shows no snapshot of what was on screen.
        lifecycleScope.launch { app.lockSettings.settings.collect { hideFromRecents(it.enabled) } }
        app.startStreams()
        // Background mode (S11): the service is started from here, where Android allows it. The
        // streams themselves are followed by the graph's StreamHost (visible, or background on).
        lifecycleScope.launch {
            val loaded = graph.await()
            val background = loaded.deviceToolSettings.settings.map { it.background }.distinctUntilChanged()
            // Photos out of sight need the service to hold the camera, taken while visible (capture-tools S6).
            val photos = loaded.agentToolGrants.grants.map { all -> all.values.any { it.isEnabled(DeviceTool.TAKE_PHOTO) } }
            val wanted = combine(background, photos) { on, camera -> on to camera }.distinctUntilChanged()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                wanted.collect { (on, photosOn) ->
                    val camera = photosOn && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    if (on) DeviceToolsService.start(this@MainActivity, camera) else DeviceToolsService.stop(this@MainActivity)
                }
            }
        }
        setContent {
            InakiTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val loaded by produceState<AppGraph?>(null) { value = graph.await() }
                    val locked by app.lock.locked.collectAsStateWithLifecycle()
                    val known by app.lock.known.collectAsStateWithLifecycle()
                    LockGate(
                        locked,
                        onUnlock = ::unlock,
                        onLeave = { moveTaskToBack(true) },
                        onShown = { if (autoPrompt.shouldAsk()) unlock() },
                        askable = known,
                    ) {
                        loaded?.let {
                            InakiApp(
                                graph = it,
                                lock = lockControl,
                                // Not handed over while locked: BACK there must leave the app, not drop the share.
                                share = share.takeUnless { locked },
                                onShareHandled = { share = null },
                                onShareClosed = ::closeShare,
                                // Not while locked either: the chat opens once the person is in.
                                openChat = chatToOpen.takeUnless { locked },
                                onOpenChatHandled = { chatToOpen = null },
                            )
                            // A dialog is its own window: it would show over the lock screen.
                            if (!locked) SecretNoticeHost(it.secretNotices)
                        } ?: Loading()
                    }
                }
            }
        }
    }

    override fun onStart() {
        // Before the screen resumes, so a lock that is due is never one frame late.
        (application as InakiApplication).lock.started()
        (application as InakiApplication).presence.setStarted(true)
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        (application as InakiApplication).presence.setStarted(false)
        (application as InakiApplication).lock.stopped()
    }

    private val lockControl = object : LockControl {
        private val app get() = application as InakiApplication
        override val settings get() = app.lockSettings.settings

        override fun enable(onNoDeviceLock: () -> Unit) {
            // Turned on only once it is proven to work here: a lock that cannot be opened is a lockout.
            when (val route = unlockRoute()) {
                UnlockRoute.LetIn -> onNoDeviceLock()
                is UnlockRoute.Ask -> {
                    requests.requestEnable()
                    authenticate(route.authenticators)
                }
            }
        }

        override fun confirmSharing(key: AgentKey, onNoDeviceLock: () -> Unit) {
            when (val route = unlockRoute()) {
                UnlockRoute.LetIn -> onNoDeviceLock()
                is UnlockRoute.Ask -> {
                    shareTarget = key
                    requests.requestShare()
                    authenticate(route.authenticators, R.string.device_tools_share_prompt)
                }
            }
        }

        override fun disable() {
            app.appScope.launch { app.lockSettings.setEnabled(false) }
        }

        override fun setTimeout(minutes: Int) {
            app.appScope.launch { app.lockSettings.setTimeout(minutes) }
        }
    }

    private fun unlock() {
        when (val route = unlockRoute()) {
            // A device whose screen lock was removed has nothing to ask for: the lock cannot hold.
            UnlockRoute.LetIn -> (application as InakiApplication).lock.unlocked()
            is UnlockRoute.Ask -> authenticate(route.authenticators)
        }
    }

    private fun unlockRoute() = unlockRoute(
        status = BiometricManager.from(this).canAuthenticate(AUTHENTICATORS),
        deviceSecure = getSystemService(KeyguardManager::class.java).isDeviceSecure,
        sdk = Build.VERSION.SDK_INT,
        authenticators = AUTHENTICATORS,
    )

    /** What a success does is read when it arrives, so it still holds after a rotation. */
    private val promptCallback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            requests.succeeded()
        }

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            requests.failed()
            if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_CANCELED) {
                Toast.makeText(this@MainActivity, errString, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun authenticate(authenticators: Int, title: Int = R.string.lock_prompt_title) {
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(title))
                .setAllowedAuthenticators(authenticators)
                .build(),
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedContent(intent, contentResolver)?.let { share = it }
        chatToOpen(intent)?.let { chatToOpen = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SHARE_HANDLED, share == null)
        outState.putBoolean(ENABLE_REQUESTED, requests.enableRequested)
        outState.putBoolean(SHARE_REQUESTED, requests.shareRequested)
        shareTarget?.let {
            outState.putString(SHARE_SERVER, it.serverId)
            outState.putString(SHARE_AGENT, it.agentId)
        }
    }

    /** Giving up a share goes back to the app it came from. */
    private fun closeShare() {
        share = null
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) finish()
    }

    companion object {
        /**
         * What a notification opens the app with: the copy already open, brought back to the front
         * with whatever was over it closed. Without both flags a tap can stack a second copy of the
         * app, and Back would go through every one of them.
         */
        fun reuseIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        private const val SHARE_HANDLED = "share_handled"
        private const val ENABLE_REQUESTED = "lock_enable_requested"
        private const val SHARE_REQUESTED = "share_tools_requested"
        private const val SHARE_SERVER = "share_tools_server"
        private const val SHARE_AGENT = "share_tools_agent"

        /** D-22. Android 10 cannot combine a strong biometric with the device credential. */
        private val AUTHENTICATORS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        } else {
            BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        }
    }
}
