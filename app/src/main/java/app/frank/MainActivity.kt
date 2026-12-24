package app.frank

import android.content.ClipData
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextAlign
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.frank.connections.SecureDropNoticePrefs
import app.frank.connections.SecureKvDrops
import app.frank.di.StartupFailureKind
import app.frank.nav.AppDeepLinks
import app.frank.nav.AppNav
import app.frank.nav.AppNavDeps
import app.frank.ui.AppButton
import app.frank.ui.AppButtonSize
import app.frank.ui.AppTextButton
import app.frank.ui.ChatKeepAwake
import app.frank.ui.ClearFocusOnDismiss
import app.frank.ui.ConfirmDialog
import app.frank.ui.Dimens
import app.frank.ui.FrankSplash
import app.frank.ui.FrankTheme
import app.frank.ui.KeepScreenOnEffect
import app.frank.ui.InfoDialog
import app.frank.ui.SplashPalette
import app.frank.settings.LocalDateFormat
import app.frank.settings.KeepScreenOnMode
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import app.frank.ui.LocalWidthClass
import app.frank.ui.currentWidthClass
import app.frank.ui.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.minutes
import timber.log.Timber

/** AppCompatActivity (not ComponentActivity) so the per-app language backport can
 *  apply locales through the AppCompat delegate on API <= 32; on 13+ the framework's
 *  LocaleManager handles it process-wide. See [app.frank.ui.AppLanguage]. */
class MainActivity : AppCompatActivity() {

    @OptIn(ExperimentalCoroutinesApi::class) // flatMapLatest in the readiness gate below
    override fun onCreate(savedInstanceState: Bundle?) {
        // Starting theme is Theme.Frank.Splash: the platform splash (and the
        // core-splashscreen backport on API 29-30) paints only the deep-forest
        // ground. Install before super so the helper resolves it to Theme.Frank;
        // the in-app FrankSplash draws the leaf unfurl on that same ground.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        WindowCompat.enableEdgeToEdge(window)
        // The root overlay suite's bottom bar colors the navigation-bar
        // area itself: three-button navigation must not scrim it.
        window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) {
            deliverAppDeepLink(intent)
        }
        // Resolve through the on-demand providers rather than the App.graph lateinit:
        // an unusual startup order then materializes the graph instead of crashing
        // with UninitializedPropertyAccessException before the error path can render.
        val appGraph = application.appGraph()
        // A UiPrefs seed that failed must not replace the startup error screen with a
        // crash: the theme falls back to its defaults and the gate reports the seed
        // failure, which is the one startup failure that a retry can heal.
        val uiPrefs = runCatching { appGraph.uiPrefs }.getOrNull()
        // Cold start = a fresh activity over a process whose startup has not
        // resolved yet. Warm recreations (rotation, deep-link intent while the
        // task lives) skip the in-app splash: the ready content is already there.
        val coldStart = savedInstanceState == null && !appGraph.appStartup.dataReady.value
        if (coldStart) {
            // Behind the first Compose frame and outside rounded window corners:
            // the forest ground, never the post-splash theme's light surface.
            window.setBackgroundDrawable(ColorDrawable(SplashPalette.ground.toArgb()))
        }
        setContent {
            // AppStartup's IO loader constructs uiPrefs as its very first action,
            // ahead of the file sweeps and the database open, so these are
            // in-memory reads by the time composition runs — the blocking seed
            // read belongs to the loader's IO thread. Only a launch whose
            // activity wins the race against even that first seed pays one small
            // bounded prefs read here; accepted.
            val theme by uiPrefs?.theme.collectOr(ThemeMode.SYSTEM)
            val palette by uiPrefs?.palette.collectOr(ThemePalette.FOREST)
            val amoledDark by uiPrefs?.amoledDark.collectOr(false)
            val useSystemFont by uiPrefs?.useSystemFont.collectOr(false)
            val useDynamicColor by uiPrefs?.useDynamicColor.collectOr(false)
            val keepScreenOn by uiPrefs?.keepScreenOn.collectOr(KeepScreenOnMode.WHILE_RUN)
            val chatVisible by ChatKeepAwake.chatVisible.collectAsStateWithLifecycle()
            val dataReady by appGraph.appStartup.dataReady.collectAsStateWithLifecycle()
            val startupError by appGraph.appStartup.startupError.collectAsStateWithLifecycle()
            val startupFailureKind by appGraph.appStartup.failureKind.collectAsStateWithLifecycle()
            val startupRetryable by appGraph.appStartup.retryable.collectAsStateWithLifecycle()
            val unsupportedDevice by appGraph.appStartup.unsupportedDevice.collectAsStateWithLifecycle()
            val secureDropped by SecureKvDrops.dropped.collectAsStateWithLifecycle()
            val secureDropNoticeShown by SecureDropNoticePrefs.shown.collectAsStateWithLifecycle()
            val onboardingDone by app.frank.onboarding.OnboardingPrefs.isDone.collectAsStateWithLifecycle()
            // Cold-start splash overlay: true once it has finished (or on a warm
            // recreation, which skips it). Saved so rotation mid-splash restores the
            // stage instead of restarting startup.
            var splashDone by rememberSaveable { mutableStateOf(!coldStart) }
            // First frame the user can actually see and act on: the ready content,
            // once a cold-start splash has finished its exit. The macrobenchmark
            // StartupTimingMetric ends its timeToFullDrawnMs here, not under the
            // overlay.
            LaunchedEffect(dataReady, splashDone) {
                if (dataReady && splashDone) reportFullyDrawn()
            }
            // The wizard's completion is not an onResume: sync once here so the new
            // home can show Health Connect data immediately, after the wizard has
            // finished writing the first body values. The coordinator coalesces this
            // with the resume trigger of the same launch.
            LaunchedEffect(dataReady, onboardingDone) {
                if (!dataReady || !onboardingDone) return@LaunchedEffect
                application.requestHealthConnectSync("post-onboarding")
            }
            // The diary's date-format setting, shared with chat/household surfaces through a
            // composition local. Gated on dataReady like every other store read.
            val dateFormat by remember {
                appGraph.appStartup.dataReady.flatMapLatest { ready ->
                    if (ready) appGraph.nutritionRepo.settings.map { it.dateFormat } else flowOf<String?>(
                        null
                    )
                }
            }.collectAsStateWithLifecycle(initialValue = null)
            // chatRunManager is lazy on database: only touch its flow once stores are ready.
            val turnRunning by remember {
                appGraph.appStartup.dataReady.flatMapLatest { ready ->
                    if (ready) appGraph.chatRunManager.anyActive else flowOf(false)
                }
            }.collectAsStateWithLifecycle(initialValue = false)
            KeepScreenOnEffect(active = keepScreenOn.isActive(chatVisible, turnRunning))
            FrankTheme(
                mode = theme,
                useSystemFont = useSystemFont,
                useDynamicColor = useDynamicColor,
                palette = palette,
                amoledDark = amoledDark,
                windowBackgroundOverride = if (!splashDone) SplashPalette.ground else null,
            ) {
                CompositionLocalProvider(
                    LocalWidthClass provides currentWidthClass(),
                    LocalDateFormat provides dateFormat,
                ) {
                    ClearFocusOnDismiss {
                        when {
                            // A 32-bit-only device cannot run this build at all:
                            // checked before dataReady and startupError, since both
                            // stay false/inconclusive by design here.
                            unsupportedDevice -> DeviceUnsupportedContent()

                            dataReady -> {
                                // One deps instance for this composition: the default
                                // would rebuild the graph seam on every recomposition.
                                val navDeps = remember { AppNavDeps.fromGraph() }
                                AppNav(deps = navDeps)
                                // Covers onboarding too: the dialog gates on dataReady,
                                // which the wizard waits behind as well.
                                SecureDropNotice(
                                    dropped = secureDropped,
                                    shown = secureDropNoticeShown,
                                    onAcknowledge = {
                                        SecureDropNoticePrefs.setShown(this@MainActivity)
                                    },
                                )
                            }

                            startupError != null -> StartupFailedContent(
                                kind = startupFailureKind,
                                error = startupError,
                                canRetry = startupRetryable,
                                onRetry = { appGraph.appStartup.retry() },
                                onRestart = {
                                    StartupRecovery.restart(this@MainActivity)
                                },
                                onReset = {
                                    // The database may have opened (a store load then
                                    // failed): close it before its files are moved, and
                                    // restart so the cached store graph is rebuilt.
                                    // NonCancellable: a rotation mid-wipe must not leave
                                    // the process alive with no database and no relaunch.
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        withContext(NonCancellable) {
                                            appGraph.appStartup.releaseDatabase()
                                            runCatching {
                                                StartupRecovery.wipeLocalData(this@MainActivity)
                                            }
                                            StartupRecovery.restart(this@MainActivity)
                                        }
                                    }
                                },
                            )

                            else -> Box(
                                Modifier
                                    .fillMaxSize()
                                    .safeDrawingPadding(),
                                contentAlignment = Alignment.Center
                            ) {
                                // Short indeterminate wait: the Expressive loading
                                // indicator, not a flat spinner.
                                AppLoadingIndicator()
                            }
                        }
                        if (!splashDone) {
                            // Cold-start leaf unfurl over the startup gate; exits
                            // once dataReady or a startup failure resolves.
                            FrankSplash(
                                ready = dataReady || startupError != null,
                                onDismissed = { splashDone = true },
                            )
                        }
                    }
                }
            }
        }
        /** Foreground ticker: while the activity is RESUMED, ask the single auto-sync
         *  owner for another attempt every 15 minutes. One lifecycle-owned loop, so a
         *  resume restarts the tick instead of stacking a second one. It needs no
         *  cancellation logic of its own: [repeatOnLifecycle] cancels it when the
         *  activity leaves RESUMED, and a sync cut short that way is safe to retry:
         *  per-group change tokens only advance for groups that completed, and a
         *  retried group re-reads idempotently, so replaying costs work, never
         *  duplicates. */
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    delay(15.minutes)
                    application.requestHealthConnectSync("periodic")
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Keep getIntent() in sync so post-warm-boot reads see the newest intent.
        setIntent(intent)
        deliverAppDeepLink(intent)
    }

    override fun onResume() {
        super.onResume()
        // A cached background process never re-runs App.onCreate, so returning users
        // pick up new Health Connect data here. Same single owner as the other two
        // triggers: it awaits the readiness and onboarding gates, and the controller
        // still applies its 15-minute cooldown and foreground re-check.
        application.requestHealthConnectSync("resume")
    }

    private fun deliverAppDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "frank" || uri.host != "app") return
        val target = AppDeepLinks.resolve(uri)
        if (target == null) {
            Timber.w("Ignored app deep link with unknown path: %s", uri)
            return
        }
        AppDeepLinks.submit(target)
    }
}

@Composable
private fun DeviceUnsupportedContent() {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(Dimens.space24),
        ) {
            Text(
                stringResource(R.string.device_unsupported_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(Dimens.space8))
            Text(
                stringResource(R.string.device_unsupported_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** One-time notice that a stored secret could not be decrypted and was removed.
 *  Extracted from the startup gate so it can be driven by a compose test without a
 *  real activity. */
@Composable
internal fun SecureDropNotice(
    dropped: Boolean,
    shown: Boolean,
    onAcknowledge: () -> Unit,
) {
    if (!dropped || shown) return
    InfoDialog(
        title = stringResource(R.string.secure_drop_notice_title),
        text = stringResource(R.string.secure_drop_notice_body),
        onDismiss = onAcknowledge,
        modifier = Modifier.testTag("secureDropNoticeDialog"),
    )
}

/** Collects [this] with the lifecycle, or a constant flow of [fallback] when the
 *  preference store never got constructed. Keeps the startup gate renderable: a
 *  failed settings seed must show the error screen, not crash on a missing provider. */
@Composable
private fun <T> StateFlow<T>?.collectOr(fallback: T): State<T> {
    val fallbackFlow = remember { MutableStateFlow(fallback) }
    return (this ?: fallbackFlow).collectAsStateWithLifecycle()
}

@Composable
internal fun StartupFailedContent(
    kind: StartupFailureKind?,
    error: Throwable?,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onRestart: () -> Unit,
    onReset: () -> Unit,
) {
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    val detail = remember(kind, error) { startupFailureDetail(kind, error) }
    val clipboard = LocalClipboard.current
    val clipLabel = stringResource(R.string.app_name)
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(Dimens.space24),
        ) {
            Text(
                stringResource(R.string.startup_failed_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(Dimens.space8))
            Text(
                stringResource(R.string.startup_failed_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (detail != null) {
                // Technical, not interface copy: the stage and the exception make a
                // support report actionable, and the crash log carries the same text.
                Spacer(Modifier.height(Dimens.space16))
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("startupFailureDetail"),
                )
            }
            Spacer(Modifier.height(Dimens.space24))
            // One filled action, chosen by diagnosis (DESIGN.md §5.3: low-emphasis
            // actions stack above the filled one). A deterministic database failure
            // makes the reset primary because nothing else can succeed; a store or
            // settings failure makes the restart primary because it may well be
            // transient. A Retry is offered only when it can actually help.
            val databaseFailure = kind == StartupFailureKind.DATABASE ||
                kind == StartupFailureKind.DATABASE_SCHEMA
            val resetIsPrimary = !canRetry && databaseFailure
            val restartIsPrimary = !canRetry && !databaseFailure
            if (!restartIsPrimary) {
                AppTextButton(
                    onClick = onRestart,
                    modifier = Modifier.testTag("startupFailureRestart"),
                ) { Text(stringResource(R.string.startup_restart_app)) }
                Spacer(Modifier.height(Dimens.space8))
            }
            if (!resetIsPrimary) {
                // Destructive and behind a confirmation: nothing about it is
                // reversible, so it is never the first thing under the thumb.
                AppTextButton(
                    onClick = { confirmReset = true },
                    destructive = true,
                    modifier = Modifier.testTag("startupFailureReset"),
                ) { Text(stringResource(R.string.startup_reset_data)) }
                Spacer(Modifier.height(Dimens.space8))
            }
            if (detail != null) {
                AppTextButton(
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipEntry(ClipData.newPlainText(clipLabel, detail))
                            )
                        }
                    },
                    modifier = Modifier.testTag("startupFailureCopy"),
                ) { Text(stringResource(R.string.startup_copy_details)) }
                Spacer(Modifier.height(Dimens.space8))
            }
            when {
                canRetry -> AppButton(
                    onClick = onRetry,
                    size = AppButtonSize.M,
                    modifier = Modifier.testTag("startupFailureRetry"),
                ) { Text(stringResource(R.string.action_retry)) }

                resetIsPrimary -> AppButton(
                    onClick = { confirmReset = true },
                    size = AppButtonSize.M,
                    destructive = true,
                    modifier = Modifier.testTag("startupFailureReset"),
                ) { Text(stringResource(R.string.startup_reset_data)) }

                else -> AppButton(
                    onClick = onRestart,
                    size = AppButtonSize.M,
                    modifier = Modifier.testTag("startupFailureRestart"),
                ) { Text(stringResource(R.string.startup_restart_app)) }
            }
        }
    }
    if (confirmReset) {
        ConfirmDialog(
            title = stringResource(R.string.startup_reset_confirm_title),
            text = stringResource(R.string.startup_reset_confirm_text),
            confirmLabel = stringResource(R.string.startup_reset_confirm_action),
            confirmTag = "startupFailureResetConfirm",
            onConfirm = {
                confirmReset = false
                onReset()
            },
            onDismiss = { confirmReset = false },
        )
    }
}

/** The failure screen's technical line: stage, exception type and the first non-blank
 *  message line, truncated. Null before a failure is recorded. */
internal fun startupFailureDetail(kind: StartupFailureKind?, error: Throwable?): String? {
    if (error == null) return null
    val stage = kind?.name ?: "STARTUP"
    val type = error::class.simpleName ?: "Throwable"
    val message = error.message.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
    val line = if (message.isBlank()) "$stage · $type" else "$stage · $type: $message"
    return line.take(MAX_FAILURE_DETAIL_CHARS)
}

private const val MAX_FAILURE_DETAIL_CHARS = 320
