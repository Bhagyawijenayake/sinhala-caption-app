package app.sinhalacaptions

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.sinhalacaptions.ui.AkuruTheme
import app.sinhalacaptions.ui.EditorScreen
import app.sinhalacaptions.ui.HomeScreen
import app.sinhalacaptions.ui.KeyScreen
import app.sinhalacaptions.ui.Night
import app.sinhalacaptions.ui.SetupScreen
import app.sinhalacaptions.ui.WorkingScreen

class MainActivity : ComponentActivity() {
    internal val studio get() = (application as AkuruApp).studio

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        setContent { AkuruTheme { App(studio) } }
    }

    override fun onStart() {
        super.onStart()
        studio.onShown()
        studio.lookForUpdate(asked = false)
    }

    override fun onStop() {
        super.onStop()
        studio.onHidden()
    }

    @Composable
    private fun App(studio: Studio) {
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(studio.notice) {
            studio.notice?.let { snack.showSnackbar(it, withDismissAction = true, duration = androidx.compose.material3.SnackbarDuration.Long); studio.notice = null }
        }
        val busy = studio.screen == Screen.WORKING || studio.export is Export.Running
        // Android 13 and newer ask before an app may show its progress as a notification.
        val ask = rememberLauncherForActivityResult(RequestPermission()) {}
        LaunchedEffect(busy) {
            if (busy && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        Box(Modifier.fillMaxSize().background(Night).safeDrawingPadding().imePadding()) {
            AnimatedContent(studio.screen, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith fadeOut() }, label = "screen") {
                when (it) {
                    Screen.KEY -> KeyScreen(studio)
                    Screen.HOME -> HomeScreen(studio)
                    Screen.SETUP -> SetupScreen(studio)
                    Screen.WORKING -> WorkingScreen(studio)
                    Screen.EDITOR -> EditorScreen(studio)
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp))
        }
        if (BuildConfig.SELF_UPDATE) UpdateDialog(studio)
        ConsentDialog(studio)
    }

    /** Google Play asks for this question before personal content leaves the phone. */
    @Composable
    private fun ConsentDialog(studio: Studio) {
        if (studio.consent == null) return
        val web = LocalUriHandler.current
        AlertDialog(studio::disagree, title = { Text("Send the sound to Google?") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("To write your captions, Akuru sends the sound of your video, the caption text, and the names and words you add or correct to Google's AI, Gemini. The picture stays on your phone.")
                Text("With a free key, Google may use this to improve its products, and people who work for Google may read or hear it. Don't use videos with private talk.", Modifier.padding(top = 12.dp))
                Text("You must be 18 or older to use a Gemini key.", Modifier.padding(top = 12.dp))
                TextButton({ web.openUri(BuildConfig.PRIVACY_URL) }, contentPadding = PaddingValues(0.dp)) { Text("Read the privacy policy") }
            } },
            confirmButton = { TextButton(studio::agree) { Text("Agree") } },
            dismissButton = { TextButton(studio::disagree) { Text("Not now") } })
    }

    @Composable
    private fun UpdateDialog(studio: Studio) {
        val update = studio.update ?: return
        val allow = rememberLauncherForActivityResult(StartActivityForResult()) {
            val now = studio.update
            if (now is Update.Install && packageManager.canRequestPackageInstalls()) studio.installUpdate(now.file)
        }
        when (update) {
            is Update.Ready -> if (studio.screen != Screen.WORKING && studio.export == null) AlertDialog(studio::closeUpdate,
                title = { Text("Version ${update.release.name} is ready") },
                text = { Text((update.release.notes + "\n\nYour projects stay saved.").trim()) },
                confirmButton = { TextButton({ studio.downloadUpdate(update.release) }) { Text("Update") } },
                dismissButton = { TextButton(studio::closeUpdate) { Text("Later") } })
            is Update.Downloading -> AlertDialog({}, title = { Text("Downloading the update") }, confirmButton = {},
                text = { Column { LinearProgressIndicator({ update.percent / 100f }, Modifier.fillMaxWidth()); Text("${update.percent}%", Modifier.padding(top = 8.dp)) } })
            is Update.Install -> if (packageManager.canRequestPackageInstalls()) LaunchedEffect(update) { studio.installUpdate(update.file) }
                else AlertDialog(studio::closeUpdate, title = { Text("Allow updates once") },
                    text = { Text("Android will open a settings page. Turn on \"Allow from this source\", then come back.") },
                    confirmButton = { TextButton({ allow.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }) { Text("Open settings") } },
                    dismissButton = { TextButton(studio::closeUpdate) { Text("Later") } })
        }
    }
}
