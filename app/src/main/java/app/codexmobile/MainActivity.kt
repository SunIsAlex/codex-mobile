package app.codexmobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import app.codexmobile.notify.CodexService
import app.codexmobile.ui.CodexNavHost
import app.codexmobile.ui.CodexTheme

class MainActivity : ComponentActivity() {
    private val initialRoute = mutableStateOf<String?>(null)

    private val requestNotifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* optional */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        handleIntent(intent)
        app.codexmobile.ui.applyTheme(repository.settings.theme, resources.configuration)
        setContent {
            CodexTheme {
                CodexNavHost(
                    repo = repository,
                    directRepo = directRepository,
                    initialRoute = initialRoute.value,
                    onRouteConsumed = { initialRoute.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        repository.setForeground(true)
        if (repository.settings.isConfigured()) {
            CodexService.start(this)
        }
    }

    override fun onStop() {
        super.onStop()
        repository.setForeground(false)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            ACTION_OPEN_TERMINAL -> {
                initialRoute.value = "terminal"
                return
            }
            Intent.ACTION_VIEW -> {
                val uriStr = intent.dataString
                if (!uriStr.isNullOrBlank() && uriStr.startsWith("codexmobile://", ignoreCase = true)) {
                    repository.receivePairingDeepLink(uriStr)
                    return
                }
            }
        }
        val threadId = intent.getStringExtra(EXTRA_THREAD_ID)
        if (!threadId.isNullOrBlank()) {
            initialRoute.value = "session/$threadId"
        }
    }

    companion object {
        const val ACTION_OPEN_TERMINAL = "app.codexmobile.OPEN_TERMINAL"
        const val EXTRA_THREAD_ID = "thread_id"
    }
}
