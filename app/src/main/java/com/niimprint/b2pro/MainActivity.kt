package com.niimprint.b2pro

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.niimprint.b2pro.model.AppThemeMode
import com.niimprint.b2pro.model.BackupManager
import com.niimprint.b2pro.model.LcscQrCodec
import com.niimprint.b2pro.ui.PrinterAppViewModel
import com.niimprint.b2pro.ui.components.BluetoothConnectSheet
import com.niimprint.b2pro.ui.components.DataImportConfirmSheet
import com.niimprint.b2pro.ui.components.IosBottomTabBar
import com.niimprint.b2pro.ui.components.IosTabItem
import com.niimprint.b2pro.ui.components.IosTopBar
import com.niimprint.b2pro.ui.components.LabelSizeSheet
import com.niimprint.b2pro.ui.components.LanReceiveBackupSheet
import com.niimprint.b2pro.ui.components.LanShareBackupSheet
import com.niimprint.b2pro.ui.components.PrintConfirmAndProgressSheet
import com.niimprint.b2pro.ui.components.QrScannerOverlay
import com.niimprint.b2pro.ui.components.SoftwareUpdateSheet
import com.niimprint.b2pro.ui.screens.DeviceScreen
import com.niimprint.b2pro.ui.screens.LcscMaterialScreen
import com.niimprint.b2pro.ui.screens.PcbScreen
import com.niimprint.b2pro.ui.screens.RecycleBinScreen
import com.niimprint.b2pro.ui.screens.StorageBoxScreen
import com.niimprint.b2pro.ui.theme.IosTheme
import com.niimprint.b2pro.ui.theme.NiimIosTheme
import kotlinx.coroutines.delay

private enum class ScanPurpose(val title: String, val subtitle: String) {
    LCSC_MATERIAL("扫描物料二维码", "支持嘉立创原袋二维码与自制物料标签二维码，自动提取型号与盒格"),
    BOX_LOOKUP("扫码查盒 / 查物料", "扫描盒子码或物料码，立即查看盒内全部物料"),
    SELECT_BOX_FOR_LCSC("扫描盒子二维码", "扫描目标存储盒上的二维码以绑定该盒"),
    NEW_BOX_CODE("扫描绑定盒子编号", "扫描盒子已有二维码作为该盒子的唯一编号"),
    CELL_MATERIAL("扫描物料放入此格", "扫描嘉立创物料二维码，自动填入型号并记录到当前格子"),
    PCB_MATERIAL_SEARCH("扫描定位 PCB 物料", "扫描原嘉立创物料二维码或自制物料二维码，自动高亮定位"),
    LAN_SYNC_QR("扫描局域网同步二维码", "对准发送方手机屏幕上的二维码，立即从局域网拉取数据")
}

class MainActivity : ComponentActivity() {

    private val viewModel: PrinterAppViewModel by viewModels()
    private val openPcbTabTrigger = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        setContent {
            val themeMode by viewModel.themeMode.collectAsState()
            val darkTheme = when (themeMode) {
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }
            NiimIosTheme(darkTheme = darkTheme) {
                NiimB2ProApp(
                    vm = viewModel,
                    openPcbTabTrigger = openPcbTabTrigger.intValue
                )
            }
        }
        handleIncomingFileIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingFileIntent(intent)
    }

    private fun handleIncomingFileIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val uri: Uri = intent.data ?: return
            viewModel.handleIncomingExternalUri(uri) {
                openPcbTabTrigger.intValue++
            }
        }
    }
}

@Composable
private fun NiimB2ProApp(
    vm: PrinterAppViewModel,
    openPcbTabTrigger: Int = 0
) {
    val context = LocalContext.current
    val c = IosTheme.colors

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(openPcbTabTrigger) {
        if (openPcbTabTrigger > 0) {
            selectedTab = 2
        }
    }

    val deviceState by vm.deviceState.collectAsState()
    val showBleSheet by vm.showBluetoothSheet.collectAsState()
    val showPrintSheet by vm.showPrintSheet.collectAsState()
    val showSizeSheet by vm.showSizeSheet.collectAsState()
    val showUpdateSheet by vm.showUpdateSheet.collectAsState()
    val updateState by vm.updateState.collectAsState()
    val pendingImportBundle by vm.pendingImportBundle.collectAsState()
    val showLanShareSheet by vm.showLanShareSheet.collectAsState()
    val lanShareState by vm.lanShareState.collectAsState()
    val showLanReceiveSheet by vm.showLanReceiveSheet.collectAsState()
    val lanReceiveState by vm.lanReceiveState.collectAsState()
    val toastMsg by vm.toastMessage.collectAsState()

    // Camera QR Scanner state
    var activeScanPurpose by remember { mutableStateOf<ScanPurpose?>(null) }
    var pendingScanPurpose by remember { mutableStateOf<ScanPurpose?>(null) }
    var scannedPmEvent by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var scannedBoxCodeEvent by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var scannedCellMaterialEvent by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var scannedPcbMaterialEvent by remember { mutableStateOf<Pair<Long, String>?>(null) }

    val requiredBlePermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
        )
    } else {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_ADMIN
        )
    }

    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allGranted = grants.values.all { it }
        if (allGranted) {
            vm.startBleScan()
        } else {
            vm.showToast("需要蓝牙权限才能扫描并连接精臣打印机")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            activeScanPurpose = pendingScanPurpose
        } else {
            vm.showToast("需要相机权限才能扫描二维码")
        }
        pendingScanPurpose = null
    }

    val createBackupDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            vm.exportBackupToUri(uri)
        }
    }

    val openBackupDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.loadBackupForImportPreview(uri)
        }
    }

    val openPcbDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importPcbFromUri(uri)
        }
    }

    fun requestPermissionsAndScanBle() {
        val missing = requiredBlePermissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            vm.startBleScan()
        } else {
            blePermissionLauncher.launch(requiredBlePermissions)
        }
    }

    fun launchCameraScan(purpose: ScanPurpose) {
        val hasCamera = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCamera) {
            activeScanPurpose = purpose
        } else {
            pendingScanPurpose = purpose
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val tabs = listOf(
        IosTabItem("物料盒", Icons.Rounded.Inventory2),
        IosTabItem("打印", Icons.Rounded.QrCodeScanner),
        IosTabItem("PCB", Icons.Rounded.DeveloperBoard),
        IosTabItem("回收站", Icons.Rounded.RestoreFromTrash),
        IosTabItem("设置", Icons.Rounded.Settings)
    )
    val pageTitles = listOf(
        "物料盒",
        "打印",
        "PCB 焊接助手",
        "回收站",
        "设置"
    )

    LaunchedEffect(Unit) {
        val hasBlePerms = requiredBlePermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (hasBlePerms) {
            vm.triggerStartupAutoDiscover()
        }
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(2300)
            vm.consumeToast()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.groupedBackground)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            IosTopBar(
                title = pageTitles[selectedTab],
                printerState = deviceState,
                onPrinterCapsuleClick = { vm.setShowBluetoothSheet(true) }
            )

            Box(modifier = Modifier.weight(1f)) {
                Crossfade(
                    targetState = selectedTab,
                    animationSpec = tween(180),
                    label = "tabCrossfade"
                ) { tabIndex ->
                    when (tabIndex) {
                        0 -> StorageBoxScreen(
                            vm = vm,
                            scannedBoxCodeEvent = scannedBoxCodeEvent,
                            onConsumeScannedBoxCode = { scannedBoxCodeEvent = null },
                            scannedCellMaterialEvent = scannedCellMaterialEvent,
                            onConsumeScannedCellMaterial = { scannedCellMaterialEvent = null },
                            onRequestScanBoxLookup = { launchCameraScan(ScanPurpose.BOX_LOOKUP) },
                            onRequestScanBoxCodeForNew = { launchCameraScan(ScanPurpose.NEW_BOX_CODE) },
                            onRequestScanMaterialForCell = { launchCameraScan(ScanPurpose.CELL_MATERIAL) }
                        )
                        1 -> LcscMaterialScreen(
                            vm = vm,
                            scannedPmEvent = scannedPmEvent,
                            onConsumeScannedPm = { scannedPmEvent = null },
                            onRequestScanLcscQr = { launchCameraScan(ScanPurpose.LCSC_MATERIAL) },
                            onRequestScanBoxLookup = { launchCameraScan(ScanPurpose.BOX_LOOKUP) },
                            onRequestScanSelectBox = { launchCameraScan(ScanPurpose.SELECT_BOX_FOR_LCSC) },
                            onOpenBoxManager = { selectedTab = 0 }
                        )
                        2 -> PcbScreen(
                            vm = vm,
                            scannedPcbMaterialEvent = scannedPcbMaterialEvent,
                            onConsumeScannedPcbMaterial = { scannedPcbMaterialEvent = null },
                            scannedCellMaterialEvent = scannedCellMaterialEvent,
                            onConsumeScannedCellMaterial = { scannedCellMaterialEvent = null },
                            onRequestImportPcbFile = {
                                openPcbDocLauncher.launch(arrayOf("*/*"))
                            },
                            onRequestScanPcbMaterial = { launchCameraScan(ScanPurpose.PCB_MATERIAL_SEARCH) },
                            onRequestScanMaterialForCell = { launchCameraScan(ScanPurpose.CELL_MATERIAL) },
                            onJumpToLcscPrint = {
                                selectedTab = 1
                            }
                        )
                        3 -> RecycleBinScreen(vm = vm)
                        else -> DeviceScreen(
                            vm = vm,
                            onRequestSaveBackupFile = {
                                createBackupDocLauncher.launch(BackupManager.suggestedFileName())
                            },
                            onRequestImportBackupFile = {
                                openBackupDocLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            }
                        )
                    }
                }
            }

            IosBottomTabBar(
                tabs = tabs,
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
                badgeIndices = if (updateState.hasNewVersion) setOf(4) else emptySet()
            )
        }

        // Full-screen CameraX + ML Kit QR Scanner Overlay
        val scanPurpose = activeScanPurpose
        if (scanPurpose != null) {
            QrScannerOverlay(
                title = scanPurpose.title,
                subtitle = scanPurpose.subtitle,
                onResult = { raw ->
                    activeScanPurpose = null
                    val now = System.currentTimeMillis()
                    when (scanPurpose) {
                        ScanPurpose.LCSC_MATERIAL -> {
                            scannedPmEvent = now to raw
                        }
                        ScanPurpose.BOX_LOOKUP -> {
                            if (vm.handleLookupScan(raw)) {
                                selectedTab = 0
                            }
                        }
                        ScanPurpose.SELECT_BOX_FOR_LCSC -> {
                            val parsed = LcscQrCodec.parse(raw)
                            val code = parsed.boxCode ?: raw.trim()
                            val matched = vm.storageBoxes.value.firstOrNull {
                                it.boxCode.equals(code, ignoreCase = true)
                            }
                            if (matched != null) {
                                vm.selectBoxForLcsc(matched.id)
                                vm.showToast("已切换到盒子「${matched.name}」")
                            } else {
                                vm.showToast("未找到编号「$code」，请在物料盒中先创建")
                            }
                        }
                        ScanPurpose.NEW_BOX_CODE -> {
                            scannedBoxCodeEvent = now to raw
                        }
                        ScanPurpose.CELL_MATERIAL -> {
                            scannedCellMaterialEvent = now to raw
                        }
                        ScanPurpose.PCB_MATERIAL_SEARCH -> {
                            scannedPcbMaterialEvent = now to raw
                        }
                        ScanPurpose.LAN_SYNC_QR -> {
                            vm.importBackupFromLanAddress(raw)
                        }
                    }
                },
                onDismiss = { activeScanPurpose = null }
            )
        }

        // Apple Dynamic-Island style floating pill toast
        AnimatedVisibility(
            visible = toastMsg != null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 66.dp)
        ) {
            Box(
                modifier = Modifier
                    .shadow(10.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color(0xE61C1C1E))
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(
                    text = toastMsg.orEmpty(),
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }

    if (showBleSheet) {
        BluetoothConnectSheet(
            vm = vm,
            onRequestBlePermissionsAndScan = ::requestPermissionsAndScanBle,
            onDismiss = { vm.setShowBluetoothSheet(false) }
        )
    }

    if (showPrintSheet) {
        PrintConfirmAndProgressSheet(
            vm = vm,
            onDismiss = { vm.setShowPrintSheet(false) }
        )
    }

    if (showSizeSheet) {
        LabelSizeSheet(
            vm = vm,
            onDismiss = { vm.setShowSizeSheet(false) }
        )
    }

    if (showUpdateSheet) {
        SoftwareUpdateSheet(
            vm = vm,
            onDismiss = { vm.setShowUpdateSheet(false) }
        )
    }

    if (showLanShareSheet) {
        LanShareBackupSheet(
            state = lanShareState,
            onSelectionChange = { sel -> vm.updateLanShareSelection(sel) },
            onStopAndDismiss = { vm.stopLanShareSession() }
        )
    }

    if (showLanReceiveSheet) {
        LanReceiveBackupSheet(
            state = lanReceiveState,
            onSelectPeer = { peer -> vm.importBackupFromLanAddress(peer.backupUrl) },
            onFetchFromAddress = { addr -> vm.importBackupFromLanAddress(addr) },
            onRequestScanSenderQr = { launchCameraScan(ScanPurpose.LAN_SYNC_QR) },
            onDismiss = { vm.stopLanReceiveDiscovery() }
        )
    }

    val importBundle = pendingImportBundle
    if (importBundle != null) {
        DataImportConfirmSheet(
            bundle = importBundle,
            onConfirm = { strategy, selection -> vm.confirmImportBackup(strategy, selection) },
            onDismiss = { vm.dismissImportPreview() }
        )
    }
}
