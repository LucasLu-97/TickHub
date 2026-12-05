package com.luxxcas.tickhub.ui
import com.luxxcas.tickhub.di.AppGraph

import com.luxxcas.tickhub.util.t

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.luxxcas.tickhub.R
import com.luxxcas.tickhub.ui.theme.TickHubTheme
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.theme.MiuixTheme

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 权限结果无需缓存：SettingsScreen 在 onResume 时重新读取系统状态 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { TickHubApp() }
    }
}

@Composable
private fun TickHubApp() {
    // Domain ViewModels share one AppGraph, so state/instances stay consistent.
    val authVm: AuthViewModel = viewModel()
    val repoVm: RepoViewModel = viewModel()
    val ruleVm: RuleViewModel = viewModel()
    val historyVm: HistoryViewModel = viewModel()
    val settingsVm: SettingsViewModel = viewModel()
    val loginState by authVm.login.collectAsState()
    val themeMode by authVm.themeMode.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showLogs by rememberSaveable { mutableStateOf(false) }

    val darkTheme = when (themeMode) {
        0 -> false
        1 -> true
        else -> androidx.compose.foundation.isSystemInDarkTheme()
    }

    // 应用内切换主题后同步状态栏/导航栏图标颜色。
    DisposableEffect(darkTheme) {
        (context as? android.app.Activity)?.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
        onDispose { }
    }

    TickHubTheme(darkTheme = darkTheme) {
        // Composition-scoped (NOT rememberSaveable): saved state survives process
        // death, which would skip catch-up / alarm re-registration after the OS
        // kills us. Re-running on config change is idempotent and cheap.
        val startupDone = remember { mutableStateOf(false) }
        LaunchedEffect(loginState.isLoggedIn) {
            if (!loginState.isLoggedIn) {
                startupDone.value = false
                return@LaunchedEffect
            }
            if (!startupDone.value) {
                startupDone.value = true
                settingsVm.onAppReady()
                settingsVm.maybeAnnualHolidayRefresh()
            }
        }

        LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
            if (loginState.isLoggedIn) settingsVm.onAppReady()
        }

        if (!loginState.isLoggedIn) {
            LoginScreen(state = loginState, vm = authVm, configured = authVm.clientConfigured())
            return@TickHubTheme
        }

        Box(modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.background)) {
            when (tab) {
                0 -> ReposScreen(repoVm)
                1 -> RulesScreen(ruleVm)
                2 -> HistoryScreen(historyVm)
                3 -> SettingsScreen(settingsVm, onOpenLogs = { showLogs = true })
            }

            if (showLogs) {
                LogScreen(onBack = { showLogs = false })
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(MiuixTheme.colorScheme.surface)
                ) {
                    NavigationBar(color = MiuixTheme.colorScheme.surface) {
                        val labels = listOf(t("仓库"), t("规则"), t("历史"), t("设置"))
                        val icons = listOf(
                            R.drawable.ic_folder_outlined,
                            R.drawable.ic_alarm_outlined,
                            R.drawable.ic_history_outlined,
                            R.drawable.ic_settings_outlined,
                        )
                        val itemColors = NavigationBarDefaults.navigationBarItemColors(
                            selectedContentColor = MiuixTheme.colorScheme.primary,
                        )
                        labels.forEachIndexed { index, label ->
                            NavigationBarItem(
                                selected = tab == index,
                                onClick = {
                                    tab = index
                                    com.luxxcas.tickhub.util.Haptics.tick(context)
                                },
                                icon = ImageVector.vectorResource(icons[index]),
                                label = label,
                                colors = itemColors,
                            )
                        }
                    }
                }
            }
        }
    }
}
