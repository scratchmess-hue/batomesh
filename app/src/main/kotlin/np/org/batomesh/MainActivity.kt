package np.org.batomesh

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModelProvider
import np.org.batomesh.transport.MeshTransportManager
import np.org.batomesh.ui.BatoStrings
import np.org.batomesh.ui.MeshViewModel
import np.org.batomesh.ui.components.RadioReadinessBanner
import np.org.batomesh.ui.screens.*
import np.org.batomesh.ui.theme.BatoMeshTheme

private enum class BatoTab(val iconGlyph: String) {
    FEED("📡"),
    REPORT("➕"),
    RADAR("🧭"),
    CONVOY("💬"),
    DIAG("⚙")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            enableEdgeToEdge()
            val vm = ViewModelProvider(this)[MeshViewModel::class.java]
            setContent {
                BatoMeshTheme {
                    BatoMeshRootScreen(vm)
                }
            }
        } catch (t: Throwable) {
            val tv = android.widget.TextView(this).apply {
                text = "BatoMesh Startup Error:\n\n${t.stackTraceToString()}"
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(android.graphics.Color.parseColor("#0F172A"))
                setPadding(36, 64, 36, 64)
                textSize = 12f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextIsSelectable(true)
            }
            setContentView(android.widget.ScrollView(this).apply { addView(tv) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatoMeshRootScreen(vm: MeshViewModel) {
    val isNepali by vm.isNepali.collectAsState()
    val readiness by vm.radioReadiness.collectAsState()
    val statusBanner by vm.statusBanner.collectAsState()
    val strings = remember(isNepali) { BatoStrings.get(isNepali) }
    var activeTab by remember { mutableStateOf(BatoTab.FEED) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(statusBanner) {
        val msg = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearStatusBanner()
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.refreshRadios()
        vm.startSensorsAndLocation()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = strings.appTitle,
                        fontWeight = FontWeight.ExtraBold
                    )
                },
                actions = {
                    FilledTonalButton(onClick = { vm.toggleLanguage() }) {
                        Text(if (isNepali) "EN" else "नेपाली")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                BatoTab.entries.forEach { tab ->
                    val label = when (tab) {
                        BatoTab.FEED -> strings.tabFeed
                        BatoTab.REPORT -> strings.tabReport
                        BatoTab.RADAR -> strings.tabRadar
                        BatoTab.CONVOY -> strings.tabConvoy
                        BatoTab.DIAG -> strings.tabDiag
                    }
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = { Text(tab.iconGlyph) },
                        label = { Text(label, maxLines = 1) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            RadioReadinessBanner(
                readiness = readiness,
                strings = strings,
                onRequestPermissions = {
                    permLauncher.launch(MeshTransportManager.requiredPermissions().toTypedArray())
                },
                onRefresh = { vm.refreshRadios() }
            )

            when (activeTab) {
                BatoTab.FEED -> LiveFeedScreen(vm, strings, isNepali)
                BatoTab.REPORT -> ReportHazardScreen(vm, strings, isNepali)
                BatoTab.RADAR -> RadarMapScreen(vm, strings, isNepali)
                BatoTab.CONVOY -> ConvoyChatScreen(vm, strings, isNepali)
                BatoTab.DIAG -> DiagnosticsScreen(vm, strings, isNepali)
            }
        }
    }
}
