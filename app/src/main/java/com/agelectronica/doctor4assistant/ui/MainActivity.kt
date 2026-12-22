package com.agelectronica.doctor4assistant.ui

import android.Manifest
import com.agelectronica.doctor4assistant.BuildConfig
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.app.ActivityManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.agelectronica.doctor4assistant.data.local.config.DeviceSecrets
import javax.inject.Inject
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint

class KioskAdmin : DeviceAdminReceiver()

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var secrets: DeviceSecrets
    private var screenStarted by mutableStateOf(false)
    private var locked by mutableStateOf(false)
    private var session by mutableStateOf(0)
    private var exiting = false

    override fun onStart() {
        super.onStart()
        screenStarted = true
        viewModel.onStart(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }

    override fun onResume() {
        super.onResume()
        if (exiting) return
        val policy = getSystemService(DevicePolicyManager::class.java)
        val activity = getSystemService(ActivityManager::class.java)
        runCatching {
            if (policy.isDeviceOwnerApp(packageName)) {
                policy.setLockTaskPackages(ComponentName(this, KioskAdmin::class.java), arrayOf(packageName))
            }
            if (policy.isLockTaskPermitted(packageName) &&
                activity.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) startLockTask()
        }
        locked = activity.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_LOCKED
    }

    override fun onStop() {
        session++
        screenStarted = false
        viewModel.onStop()
        super.onStop()
    }

    private fun exitKiosk() {
        if (locked && runCatching { stopLockTask() }.isFailure) return
        exiting = true
        finishAndRemoveTask()
    }

    private val viewModel: AssistantViewModel by viewModels()

    private val requestMicPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && screenStarted && secrets.configured) {
            viewModel.startListening()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!BuildConfig.DEBUG) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableKioskImmersiveMode()
        // Volumen alto para piso de venta
        runCatching {
            val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (max * 0.9).toInt(), 0)
        }

        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestMicPermission.launch(Manifest.permission.RECORD_AUDIO)
        }

        setContent {
            val state by viewModel.uiState.collectAsState()
            val aiConfig by viewModel.aiConfig.collectAsState()
            val sucursalConfig by viewModel.sucursalConfig.collectAsState()

            MaterialTheme(colorScheme = darkColorScheme()) {
                BackHandler { /* La salida requiere autenticación. */ }
                if (!screenStarted) return@MaterialTheme
                key(session) {
                    Box(Modifier.fillMaxSize()) {
                        AssistantScreen(
                            secrets = secrets,
                            locked = locked,
                            onExit = ::exitKiosk,
                            state = state,
                            aiConfig = aiConfig,
                            sucursalConfig = sucursalConfig,
                            onStartListening = {
                                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                                    == PackageManager.PERMISSION_GRANTED
                                ) {
                                    viewModel.startListening()
                                } else {
                                    requestMicPermission.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            onInterrupt = { viewModel.interruptAndListen() },
                            onSubmitText = { viewModel.submitQuery(it) },
                            onSelectModel = { viewModel.updateActiveModel(it) },
                            onToggleContinuous = { viewModel.updateContinuousListening(it) },
                            onSaveSucursal = { viewModel.updateSucursalConfig(it) },
                            onResetSucursal = { viewModel.resetSucursalConfig() },
                            onResetConversation = { viewModel.resetConversation() }
                        )
                        if (BuildConfig.DEBUG) {
                            val diagnostic by viewModel.diagnostic.collectAsState()
                            if (diagnostic.isNotEmpty()) Text(
                                diagnostic, fontSize = 11.sp, color = Color.White,
                                modifier = Modifier.align(Alignment.TopEnd).background(Color.Black)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableKioskImmersiveMode()
    }

    @Suppress("DEPRECATION")
    private fun enableKioskImmersiveMode() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }
}
