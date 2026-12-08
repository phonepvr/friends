package com.phonepvr.friends

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonepvr.friends.domain.model.ThemeMode
import com.phonepvr.friends.ui.lock.LockScreen
import com.phonepvr.friends.ui.navigation.FriendsNavHost
import com.phonepvr.friends.ui.navigation.Routes
import com.phonepvr.friends.ui.onboarding.OnboardingScreen
import com.phonepvr.friends.ui.theme.FriendsTheme
import com.phonepvr.friends.data.contacts.BondContactReconciler
import com.phonepvr.friends.data.incall.CallSession
import com.phonepvr.friends.ui.incall.InCallActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    private val viewModel: MainViewModel by viewModels()

    @Inject lateinit var callSession: CallSession

    @Inject lateinit var bondContactReconciler: BondContactReconciler

    override fun onResume() {
        super.onResume()
        // Back from a permission prompt (onboarding or a screen asking for
        // contacts): start keeping bonds in sync if contacts access was just granted.
        bondContactReconciler.onPermissionsMaybeChanged()
        // If a call is live and the user lands back on the app (e.g. tapping
        // the launcher icon during a call), bounce them to the in-call screen
        // — that's what every phone app does. When the call ends, the in-call
        // Activity finishes and the app returns here normally.
        if (callSession.hasActiveCall()) {
            startActivity(
                Intent(this, InCallActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only honour the launch intent on fresh creation. On rotation /
        // configuration change the activity is rebuilt with the original
        // intent and we don't want to re-trigger the deep link mid-task.
        if (savedInstanceState == null) {
            viewModel.setDeepLink(deepLinkFor(intent))
        }
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val authenticated by viewModel.authenticated.collectAsStateWithLifecycle()
            val deepLink by viewModel.deepLink.collectAsStateWithLifecycle()
            val current = settings
            // Toggle FLAG_SECURE in lockstep with the setting so screenshots,
            // screen recordings, casts and the recents preview are blocked
            // whenever the user wants them blocked.
            LaunchedEffect(current?.hideFromScreenshots) {
                if (current?.hideFromScreenshots == true) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            FriendsTheme(
                themeMode = current?.themeMode ?: ThemeMode.SYSTEM,
                dynamicColor = current?.dynamicColorEnabled ?: false,
            ) {
                when {
                    // Wait for the first settings read so the lock and theme
                    // are correct before anything is drawn.
                    current == null -> Surface(modifier = Modifier.fillMaxSize()) {}

                    !current.hasSeenOnboarding ->
                        OnboardingScreen(onDone = viewModel::markOnboardingSeen)

                    current.appLockEnabled && !authenticated ->
                        LockScreen(onUnlocked = viewModel::onAuthenticated)

                    else -> {
                        NotificationPermissionEffect()
                        FriendsNavHost(
                            initialDeepLink = deepLink,
                            onDeepLinkConsumed = { viewModel.setDeepLink(null) },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTop launchMode reuses this activity instance for new
        // launches (e.g. tapping a widget row while the app is alive).
        // Update the stored intent and push the new deep link through so
        // the NavHost reacts.
        setIntent(intent)
        viewModel.setDeepLink(deepLinkFor(intent))
    }

    override fun onStop() {
        super.onStop()
        // Re-lock when the app genuinely leaves the foreground, but not for a
        // configuration change such as rotation.
        if (!isChangingConfigurations) {
            viewModel.onMovedToBackground()
        }
    }

    private fun deepLinkFor(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.getBooleanExtra(EXTRA_OPEN_BACKUP, false)) return Routes.BACKUP
        val personId = intent.getLongExtra(EXTRA_OPEN_PERSON_ID, -1L)
        if (personId > 0L) return Routes.personDetail(personId)
        intent.getStringExtra(EXTRA_OPEN_CALL_HISTORY)?.takeIf { it.isNotBlank() }?.let {
            return Routes.callHistory(it)
        }
        // ACTION_DIAL / ACTION_VIEW + tel: lands on the full-screen
        // dialpad with the number pre-filled. We push the dialpad on
        // top of whatever's already on the stack so backing out
        // returns the user to where they were.
        val isDialerIntent = intent.action == Intent.ACTION_DIAL ||
            (intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "tel")
        if (isDialerIntent) {
            val number = intent.data
                ?.takeIf { it.scheme == "tel" }
                ?.schemeSpecificPart
                ?.trim()
            return Routes.dialpad(number)
        }
        // Opening a .vcf attachment: VIEW on a content/file URI whose type or
        // extension is a vCard. Route to the import-preview screen with the
        // URI carried as an arg. The read grant rides on this Activity for
        // its lifetime (singleTop keeps the instance alive), and the import
        // ViewModel reads the file a moment later while it's still valid —
        // no persistable grant needed, which matters because attachment
        // intents rarely offer one.
        if (intent.action == Intent.ACTION_VIEW) {
            val data = intent.data
            // content:// only. A file:// URI lets another app point the importer at
            // a path inside Bondwidth's own storage; modern senders use content://.
            if (data != null && data.scheme == "content" && isVCardIntent(intent)) {
                return Routes.importVcard(data.toString())
            }
            // An interactions file (JSON) opened from a file manager or another
            // app. It goes to a review screen: nothing is added until the user
            // taps Add, so another app can't write to the timeline on its own.
            if (data != null && data.scheme == "content" && isJsonIntent(intent, data)) {
                return Routes.importInteractions(data.toString())
            }
        }
        // The same file shared to Bondwidth (share sheet, or an automation app
        // the user set up). Same review screen, same content://-only rule.
        if (intent.action == Intent.ACTION_SEND) {
            val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            if (stream != null && stream.scheme == "content" && isJsonIntent(intent, stream)) {
                return Routes.importInteractions(stream.toString())
            }
        }
        return null
    }

    /** True for a JSON file: by mime type, or by a .json name when the type is generic. */
    private fun isJsonIntent(intent: Intent, uri: Uri): Boolean {
        val type = intent.type ?: runCatching { contentResolver.getType(uri) }.getOrNull()
        if (type != null && type.equals(JSON_MIME_TYPE, ignoreCase = true)) return true
        return uri.toString().lowercase().endsWith(".json")
    }

    /**
     * True when [intent] looks like a vCard open: a recognised vCard mime
     * type, or a .vcf path when the sender didn't set a useful type (common
     * for file managers, which often send application/octet-stream).
     */
    private fun isVCardIntent(intent: Intent): Boolean {
        val type = intent.type ?: contentResolver.getType(intent.data ?: return false)
        if (type != null && VCARD_MIME_TYPES.any { type.equals(it, ignoreCase = true) }) {
            return true
        }
        val path = intent.data?.toString()?.lowercase().orEmpty()
        return path.endsWith(".vcf")
    }

    companion object {
        /** True on the launch intent when the user tapped a backup-nudge notification. */
        const val EXTRA_OPEN_BACKUP = "com.phonepvr.friends.OPEN_BACKUP"

        /** Person id (Long) carried by widget-row deep links. */
        const val EXTRA_OPEN_PERSON_ID = "com.phonepvr.friends.OPEN_PERSON_ID"

        /** Phone number (String) carried by a missed-call notification tap. */
        const val EXTRA_OPEN_CALL_HISTORY = "com.phonepvr.friends.OPEN_CALL_HISTORY"

        private const val JSON_MIME_TYPE = "application/json"

        /** Mime types contacts apps stamp on vCard files. */
        private val VCARD_MIME_TYPES = listOf(
            "text/x-vcard",
            "text/vcard",
            "text/directory",
        )
    }
}

/** Requests POST_NOTIFICATIONS once per launch on Android 13+. */
@Composable
private fun NotificationPermissionEffect() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* If denied, notifications simply stay off. */ }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
