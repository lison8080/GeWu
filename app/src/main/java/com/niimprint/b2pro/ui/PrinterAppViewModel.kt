package com.niimprint.b2pro.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.CookieManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.niimprint.b2pro.cloud.JlcCloudClient
import com.niimprint.b2pro.cloud.JlcCloudPcbItem
import com.niimprint.b2pro.cloud.JlcCloudProject
import com.niimprint.b2pro.cloud.JlcProjectPcbBundle
import com.niimprint.b2pro.cloud.LanPeerInfo
import com.niimprint.b2pro.cloud.LanReceiveState
import com.niimprint.b2pro.cloud.LanShareState
import com.niimprint.b2pro.cloud.LanSyncEngine
import com.niimprint.b2pro.model.AppBackupBundle
import com.niimprint.b2pro.model.AppPreferences
import com.niimprint.b2pro.model.AppThemeMode
import com.niimprint.b2pro.model.BackupManager
import com.niimprint.b2pro.model.BackupSelection
import com.niimprint.b2pro.model.BarcodeElement
import com.niimprint.b2pro.model.BatchVariableResolver
import com.niimprint.b2pro.model.BoxConflictResolution
import com.niimprint.b2pro.model.BoxLabelTemplate
import com.niimprint.b2pro.model.DeletedBoxEntry
import com.niimprint.b2pro.model.DeletedMaterialEntry
import com.niimprint.b2pro.model.DeletedPcbEntry
import com.niimprint.b2pro.model.EasyEdaPcbParser
import com.niimprint.b2pro.model.IconElement
import com.niimprint.b2pro.model.ImageElement
import com.niimprint.b2pro.model.ImportStrategy
import com.niimprint.b2pro.model.LabelDocument
import com.niimprint.b2pro.model.LabelElement
import com.niimprint.b2pro.model.LabelIconKind
import com.niimprint.b2pro.model.LastPrinterRecord
import com.niimprint.b2pro.model.LcscMaterialSlot
import com.niimprint.b2pro.model.LcscQrCodec
import com.niimprint.b2pro.model.LcscQuadSheet
import com.niimprint.b2pro.model.MaterialLabelTemplate
import com.niimprint.b2pro.model.PcbBoard
import com.niimprint.b2pro.model.PcbConflictResolution
import com.niimprint.b2pro.model.PcbProjectRepository
import com.niimprint.b2pro.model.QrCodeElement
import com.niimprint.b2pro.model.RecycleBinConflictChecker
import com.niimprint.b2pro.model.RecycleBinRepository
import com.niimprint.b2pro.model.RecycleBinState
import com.niimprint.b2pro.model.ShapeElement
import com.niimprint.b2pro.model.ShapeKind
import com.niimprint.b2pro.model.StorageBox
import com.niimprint.b2pro.model.StorageBoxRepository
import com.niimprint.b2pro.model.TableElement
import com.niimprint.b2pro.model.TemplateRepository
import com.niimprint.b2pro.model.TextAlignMode
import com.niimprint.b2pro.model.TextElement
import com.niimprint.b2pro.ui.components.JlcCloudUiState
import com.niimprint.b2pro.ui.components.PcbLabelDocumentBuilder
import com.niimprint.b2pro.ui.components.PcbViewSide
import com.niimprint.b2pro.protocol.AutoShutdownTime
import com.niimprint.b2pro.protocol.DiscoveredPrinter
import com.niimprint.b2pro.protocol.DitherMode
import com.niimprint.b2pro.protocol.LabelType
import com.niimprint.b2pro.protocol.NiimbotPrinterClient
import com.niimprint.b2pro.protocol.PrintJobConfig
import com.niimprint.b2pro.render.LabelRenderer
import com.niimprint.b2pro.update.AppUpdateState
import com.niimprint.b2pro.update.AppUpdater
import com.niimprint.b2pro.update.UpdateStage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.min

enum class BatchMode {
    SEQUENCE,
    LINES
}

data class BatchPrintSpec(
    val mode: BatchMode = BatchMode.SEQUENCE,
    val prefix: String = "SN-",
    val suffix: String = "",
    val startNumber: Int = 1,
    val count: Int = 5,
    val step: Int = 1,
    val padDigits: Int = 4,
    val rawLines: String = "苹果,¥12.8/kg\n蓝莓,¥29.9/盒\n车厘子,¥58.0/盒"
) {
    fun buildVariableRows(): List<Map<String, String>> {
        return when (mode) {
            BatchMode.SEQUENCE -> {
                val safeCount = count.coerceIn(1, 99)
                (0 until safeCount).map { idx ->
                    val n = startNumber + idx * step.coerceAtLeast(1)
                    val formatted = "$prefix${n.toString().padStart(padDigits.coerceIn(1, 8), '0')}$suffix"
                    mapOf("{N}" to formatted, "{1}" to formatted)
                }
            }
            BatchMode.LINES -> {
                rawLines.lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(99)
                    .mapIndexed { idx, line ->
                        val cols = line.split(",", "，", "\t").map { it.trim() }
                        val map = LinkedHashMap<String, String>()
                        map["{N}"] = cols.firstOrNull() ?: line
                        cols.forEachIndexed { cIdx, v ->
                            map["{${cIdx + 1}}"] = v
                        }
                        map["{#}"] = (idx + 1).toString()
                        map
                    }
            }
        }
    }
}

class PrinterAppViewModel(application: Application) : AndroidViewModel(application) {

    val printerClient = NiimbotPrinterClient(application)
    private val templateRepo = TemplateRepository(application)
    private val storageBoxRepo = StorageBoxRepository(application)
    private val pcbRepo = PcbProjectRepository(application)
    private val recycleBinRepo = RecycleBinRepository(application)
    private val appPrefs = AppPreferences(application)

    private val _recycleBin = MutableStateFlow(recycleBinRepo.load())
    val recycleBin: StateFlow<RecycleBinState> = _recycleBin.asStateFlow()

    private val _pcbBoards = MutableStateFlow(pcbRepo.loadAll())
    val pcbBoards: StateFlow<List<PcbBoard>> = _pcbBoards.asStateFlow()

    private val _activePcbId = MutableStateFlow(_pcbBoards.value.firstOrNull()?.id)
    val activePcbId: StateFlow<String?> = _activePcbId.asStateFlow()

    private val _isImportingPcb = MutableStateFlow(false)
    val isImportingPcb: StateFlow<Boolean> = _isImportingPcb.asStateFlow()

    private val jlcPrefs = application.getSharedPreferences("jlc_cloud_session", Context.MODE_PRIVATE)
    private val _jlcCloudState = MutableStateFlow(JlcCloudUiState())
    val jlcCloudState: StateFlow<JlcCloudUiState> = _jlcCloudState.asStateFlow()

    private val _showJlcLoginDialog = MutableStateFlow(false)
    val showJlcLoginDialog: StateFlow<Boolean> = _showJlcLoginDialog.asStateFlow()

    private val _showJlcProjectBrowser = MutableStateFlow(false)
    val showJlcProjectBrowser: StateFlow<Boolean> = _showJlcProjectBrowser.asStateFlow()

    private var lanShareServer: LanSyncEngine.ShareServer? = null
    private var lanPeerDiscoverer: LanSyncEngine.PeerDiscoverer? = null

    private val _showLanShareSheet = MutableStateFlow(false)
    val showLanShareSheet: StateFlow<Boolean> = _showLanShareSheet.asStateFlow()

    private val _lanShareState = MutableStateFlow(LanShareState())
    val lanShareState: StateFlow<LanShareState> = _lanShareState.asStateFlow()

    private val _showLanReceiveSheet = MutableStateFlow(false)
    val showLanReceiveSheet: StateFlow<Boolean> = _showLanReceiveSheet.asStateFlow()

    private val _lanReceiveState = MutableStateFlow(LanReceiveState())
    val lanReceiveState: StateFlow<LanReceiveState> = _lanReceiveState.asStateFlow()

    val deviceState = printerClient.deviceState
    val printJobState = printerClient.printJobState
    val scannedDevices = printerClient.scannedDevices
    val isScanning = printerClient.isScanning

    val builtInTemplates: List<LabelDocument> = TemplateRepository.builtInPresets()

    private val _userTemplates = MutableStateFlow(templateRepo.loadUserTemplates())
    val userTemplates: StateFlow<List<LabelDocument>> = _userTemplates.asStateFlow()

    private val _document = MutableStateFlow(builtInTemplates.first().copy(id = UUID.randomUUID().toString()))
    val document: StateFlow<LabelDocument> = _document.asStateFlow()

    private val _selectedElementId = MutableStateFlow<String?>(null)
    val selectedElementId: StateFlow<String?> = _selectedElementId.asStateFlow()

    private val _simulateThermalPreview = MutableStateFlow(false)
    val simulateThermalPreview: StateFlow<Boolean> = _simulateThermalPreview.asStateFlow()

    private val _printConfig = MutableStateFlow(appPrefs.loadPrintConfig())
    val printConfig: StateFlow<PrintJobConfig> = _printConfig.asStateFlow()

    private val _themeMode = MutableStateFlow(appPrefs.loadThemeMode())
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    private val _lastPrinter = MutableStateFlow(appPrefs.loadLastPrinter())
    val lastPrinter: StateFlow<LastPrinterRecord?> = _lastPrinter.asStateFlow()

    private val _autoConnectKnown = MutableStateFlow(appPrefs.loadAutoConnectKnown())
    val autoConnectKnown: StateFlow<Boolean> = _autoConnectKnown.asStateFlow()

    private var knownPrinterAddresses: Set<String> = appPrefs.loadKnownPrinterAddresses()
    @Volatile
    private var userManuallyDisconnected = false
    private var lastAutoAttemptMac: String? = null
    private var lastAutoAttemptAt: Long = 0L
    private var autoScanTimeoutJob: Job? = null

    private val _scanAutoWrite = MutableStateFlow(appPrefs.loadScanAutoWrite())
    val scanAutoWrite: StateFlow<Boolean> = _scanAutoWrite.asStateFlow()

    private val _lastPrintWasLcscQuad = MutableStateFlow(false)
    val lastPrintWasLcscQuad: StateFlow<Boolean> = _lastPrintWasLcscQuad.asStateFlow()

    private val _batchSpec = MutableStateFlow(BatchPrintSpec())
    val batchSpec: StateFlow<BatchPrintSpec> = _batchSpec.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _showBluetoothSheet = MutableStateFlow(false)
    val showBluetoothSheet: StateFlow<Boolean> = _showBluetoothSheet.asStateFlow()

    private val _showPrintSheet = MutableStateFlow(false)
    val showPrintSheet: StateFlow<Boolean> = _showPrintSheet.asStateFlow()

    private val _showSizeSheet = MutableStateFlow(false)
    val showSizeSheet: StateFlow<Boolean> = _showSizeSheet.asStateFlow()

    private val _includeAllBle = MutableStateFlow(false)
    val includeAllBle: StateFlow<Boolean> = _includeAllBle.asStateFlow()

    private val _soundEnabled = MutableStateFlow(true)
    val soundEnabled: StateFlow<Boolean> = _soundEnabled.asStateFlow()

    private val _autoShutdown = MutableStateFlow(AutoShutdownTime.MIN_15)
    val autoShutdown: StateFlow<AutoShutdownTime> = _autoShutdown.asStateFlow()

    private val _showUpdateSheet = MutableStateFlow(false)
    val showUpdateSheet: StateFlow<Boolean> = _showUpdateSheet.asStateFlow()

    // ==================== LCSC Material & Storage Box State ====================

    private val _storageBoxes = MutableStateFlow(storageBoxRepo.loadBoxes())
    val storageBoxes: StateFlow<List<StorageBox>> = _storageBoxes.asStateFlow()

    private val _lcscSheet = MutableStateFlow(
        LcscQuadSheet(
            template = _storageBoxes.value.firstOrNull()?.materialTemplate ?: MaterialLabelTemplate.DEFAULT
        )
    )
    val lcscSheet: StateFlow<LcscQuadSheet> = _lcscSheet.asStateFlow()

    private val _activeQuadSlotIndex = MutableStateFlow(0)
    val activeQuadSlotIndex: StateFlow<Int> = _activeQuadSlotIndex.asStateFlow()

    private val _selectedBoxIdForLcsc = MutableStateFlow(_storageBoxes.value.firstOrNull()?.id)
    val selectedBoxIdForLcsc: StateFlow<String?> = _selectedBoxIdForLcsc.asStateFlow()

    private val _inspectedBoxId = MutableStateFlow<String?>(null)
    val inspectedBoxId: StateFlow<String?> = _inspectedBoxId.asStateFlow()

    private val _highlightedCellId = MutableStateFlow<String?>(null)
    val highlightedCellId: StateFlow<String?> = _highlightedCellId.asStateFlow()

    private val _pendingImportBundle = MutableStateFlow<AppBackupBundle?>(null)
    val pendingImportBundle: StateFlow<AppBackupBundle?> = _pendingImportBundle.asStateFlow()

    private val _updateState = MutableStateFlow(
        AppUpdateState(serverUrl = AppUpdater.loadServerUrl(application))
    )
    val updateState: StateFlow<AppUpdateState> = _updateState.asStateFlow()

    private var updateDownloadJob: Job? = null

    init {
        // Silent background check on launch so users immediately see an iOS badge when a new build is ready
        checkForUpdates(silent = true)

        // Watch BLE scan results: whenever a previously connected printer is discovered, auto-connect!
        viewModelScope.launch {
            scannedDevices.collect { devices ->
                if (!_autoConnectKnown.value) return@collect
                if (userManuallyDisconnected) return@collect
                if (deviceState.value.status != com.niimprint.b2pro.protocol.ConnectionStatus.DISCONNECTED) return@collect
                if (knownPrinterAddresses.isEmpty()) return@collect

                val now = System.currentTimeMillis()
                val matched = devices.firstOrNull { dev ->
                    val mac = dev.address.uppercase()
                    mac in knownPrinterAddresses &&
                        !(mac == lastAutoAttemptMac && now - lastAutoAttemptAt < 15_000L)
                }
                if (matched != null) {
                    lastAutoAttemptMac = matched.address.uppercase()
                    lastAutoAttemptAt = now
                    autoScanTimeoutJob?.cancel()
                    printerClient.stopScan()
                    showToast("发现已连设备 ${matched.name}，自动连接中…")
                    connectToPrinter(matched)
                }
            }
        }
    }

    // Undo / Redo stacks
    private val undoStack = ArrayDeque<LabelDocument>()
    private val redoStack = ArrayDeque<LabelDocument>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private fun pushHistory(prev: LabelDocument) {
        undoStack.addLast(prev)
        while (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
        syncHistoryFlags()
    }

    private fun syncHistoryFlags() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_document.value)
        _document.value = prev
        if (_selectedElementId.value != null && prev.elements.none { it.id == _selectedElementId.value }) {
            _selectedElementId.value = null
        }
        syncHistoryFlags()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_document.value)
        _document.value = next
        syncHistoryFlags()
    }

    private fun commitDocument(recordUndo: Boolean = true, transform: (LabelDocument) -> LabelDocument) {
        val prev = _document.value
        val next = transform(prev)
        if (next == prev) return
        if (recordUndo) pushHistory(prev)
        _document.value = next
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    fun setShowBluetoothSheet(show: Boolean) {
        _showBluetoothSheet.value = show
        if (!show) printerClient.stopScan()
    }

    fun setShowPrintSheet(show: Boolean) {
        _showPrintSheet.value = show
        if (!show && !printJobState.value.isPrinting) {
            printerClient.clearPrintJobState()
        }
    }

    fun setShowSizeSheet(show: Boolean) {
        _showSizeSheet.value = show
    }

    fun setShowUpdateSheet(show: Boolean) {
        _showUpdateSheet.value = show
        if (show && _updateState.value.stage == UpdateStage.IDLE) {
            checkForUpdates(silent = false)
        }
    }

    fun updateServerUrl(rawUrl: String) {
        val saved = AppUpdater.saveServerUrl(getApplication(), rawUrl)
        _updateState.value = _updateState.value.copy(serverUrl = saved)
        showToast("已保存更新服务器地址")
        checkForUpdates(silent = false)
    }

    fun checkForUpdates(silent: Boolean = false) {
        val currentUrl = _updateState.value.serverUrl
        if (_updateState.value.stage == UpdateStage.DOWNLOADING) return
        _updateState.value = _updateState.value.copy(
            stage = UpdateStage.CHECKING,
            errorMessage = null
        )
        viewModelScope.launch {
            runCatching {
                AppUpdater.fetchReleaseInfo(currentUrl)
            }.onSuccess { info ->
                val hasNew = info.versionCode > com.niimprint.b2pro.BuildConfig.VERSION_CODE
                _updateState.value = _updateState.value.copy(
                    stage = if (hasNew) UpdateStage.UPDATE_AVAILABLE else UpdateStage.UP_TO_DATE,
                    release = info,
                    errorMessage = null,
                    lastCheckedAt = System.currentTimeMillis()
                )
                if (!silent) {
                    if (hasNew) {
                        showToast("发现新版本 ${info.versionName}")
                    } else {
                        showToast("当前已是最新版本")
                    }
                }
            }.onFailure { err ->
                val msg = err.message ?: "无法连接到更新服务器"
                _updateState.value = _updateState.value.copy(
                    stage = if (silent) UpdateStage.IDLE else UpdateStage.ERROR,
                    errorMessage = if (silent) null else "检查更新失败：$msg"
                )
                if (!silent) showToast("检查更新失败，请确认已连接同一局域网")
            }
        }
    }

    fun startDownloadUpdate() {
        val release = _updateState.value.release ?: return
        if (_updateState.value.stage == UpdateStage.DOWNLOADING) return

        updateDownloadJob?.cancel()
        _updateState.value = _updateState.value.copy(
            stage = UpdateStage.DOWNLOADING,
            downloadProgress = 0f,
            downloadedBytes = 0L,
            totalBytes = release.sizeBytes,
            errorMessage = null
        )

        updateDownloadJob = viewModelScope.launch {
            runCatching {
                AppUpdater.downloadApk(
                    context = getApplication(),
                    apkUrl = release.apkUrl,
                    expectedSize = release.sizeBytes
                ) { downloaded, total, fraction ->
                    _updateState.value = _updateState.value.copy(
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        downloadProgress = fraction
                    )
                }
            }.onSuccess { file ->
                _updateState.value = _updateState.value.copy(
                    stage = UpdateStage.READY_TO_INSTALL,
                    downloadProgress = 1f,
                    downloadedFile = file
                )
                installDownloadedUpdate()
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) {
                    _updateState.value = _updateState.value.copy(
                        stage = UpdateStage.UPDATE_AVAILABLE,
                        downloadProgress = 0f
                    )
                } else {
                    _updateState.value = _updateState.value.copy(
                        stage = UpdateStage.ERROR,
                        errorMessage = err.message ?: "安装包下载失败"
                    )
                    showToast("下载安装包失败")
                }
            }
        }
    }

    fun cancelDownloadUpdate() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
    }

    fun installDownloadedUpdate() {
        val file = _updateState.value.downloadedFile ?: return
        if (!file.exists()) {
            showToast("安装包不存在，请重新下载")
            _updateState.value = _updateState.value.copy(stage = UpdateStage.UPDATE_AVAILABLE)
            return
        }
        val launched = runCatching { AppUpdater.launchApkInstall(getApplication(), file) }.getOrElse {
            showToast("无法调起系统安装器：${it.message}")
            return
        }
        if (!launched) {
            showToast("请先开启「允许来自此来源的应用」，再返回点击安装")
        }
    }

    // ==================== Storage Box & LCSC Material Operations ====================

    private fun updateBoxes(transform: (List<StorageBox>) -> List<StorageBox>) {
        val next = transform(_storageBoxes.value)
        _storageBoxes.value = next
        storageBoxRepo.saveBoxes(next)
        if (_selectedBoxIdForLcsc.value == null || next.none { it.id == _selectedBoxIdForLcsc.value }) {
            _selectedBoxIdForLcsc.value = next.firstOrNull()?.id
        }
    }

    fun selectQuadSlot(index: Int) {
        val maxIdx = (_lcscSheet.value.slotCount - 1).coerceAtLeast(0)
        _activeQuadSlotIndex.value = index.coerceIn(0, maxIdx)
    }

    fun selectBoxForLcsc(boxId: String) {
        _selectedBoxIdForLcsc.value = boxId
        val box = _storageBoxes.value.firstOrNull { it.id == boxId } ?: return
        _lcscSheet.value = _lcscSheet.value.applyTemplate(box.materialTemplate)
        val maxIdx = (_lcscSheet.value.slotCount - 1).coerceAtLeast(0)
        if (_activeQuadSlotIndex.value > maxIdx) {
            _activeQuadSlotIndex.value = 0
        }
    }

    fun setInspectedBox(boxId: String?, highlightCellId: String? = null) {
        _inspectedBoxId.value = boxId
        _highlightedCellId.value = highlightCellId
    }

    fun createStorageBox(
        name: String,
        boxCode: String,
        rows: Int,
        cols: Int,
        numericLabels: Boolean,
        boxTemplate: BoxLabelTemplate = BoxLabelTemplate.DEFAULT,
        materialTemplate: MaterialLabelTemplate = MaterialLabelTemplate.DEFAULT
    ): StorageBox {
        val cleanCode = boxCode.trim().ifEmpty { "BOX${(_storageBoxes.value.size + 1).toString().padStart(2, '0')}" }
        val box = StorageBox.createGrid(
            name = name,
            boxCode = cleanCode,
            rows = rows,
            cols = cols,
            numericLabels = numericLabels,
            boxTemplate = boxTemplate,
            materialTemplate = materialTemplate
        )
        updateBoxes { listOf(box) + it }
        selectBoxForLcsc(box.id)
        showToast("已创建盒子「${box.name}」($cleanCode)")
        return box
    }

    fun deleteStorageBox(boxId: String) {
        val target = _storageBoxes.value.firstOrNull { it.id == boxId } ?: return
        updateBoxes { it.filterNot { b -> b.id == boxId } }
        if (_inspectedBoxId.value == boxId) _inspectedBoxId.value = null
        updateRecycleBin { bin ->
            bin.copy(
                deletedBoxes = listOf(DeletedBoxEntry(box = target)) + bin.deletedBoxes
            )
        }
        showToast("已移入回收站「${target.name}」，可随时恢复")
    }

    fun updateBoxMeta(boxId: String, name: String, boxCode: String) {
        val cleanName = name.trim().ifEmpty { "收纳盒" }
        val cleanCode = boxCode.trim().ifEmpty { "BOX01" }
        updateBoxes { list ->
            list.map {
                if (it.id == boxId) it.copy(name = cleanName, boxCode = cleanCode, updatedAt = System.currentTimeMillis())
                else it
            }
        }
        // Keep any pending slots referencing this box synchronized
        _lcscSheet.value = _lcscSheet.value.copy(
            slots = _lcscSheet.value.slots.map { slot ->
                if (slot?.boxId == boxId) slot.copy(boxName = cleanName, boxCode = cleanCode) else slot
            }
        )
        showToast("已更新盒子信息")
    }

    private val _boxUndoCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val boxUndoCounts: StateFlow<Map<String, Int>> = _boxUndoCounts.asStateFlow()
    private val boxUndoStacks = HashMap<String, ArrayDeque<StorageBox>>()

    private fun pushBoxUndoSnapshot(boxId: String) {
        val current = _storageBoxes.value.firstOrNull { it.id == boxId } ?: return
        val stack = boxUndoStacks.getOrPut(boxId) { ArrayDeque() }
        stack.addLast(current)
        while (stack.size > 30) stack.removeFirst()
        _boxUndoCounts.value = boxUndoStacks.mapValues { it.value.size }
    }

    fun undoBoxLayout(boxId: String) {
        val stack = boxUndoStacks[boxId]
        if (stack.isNullOrEmpty()) {
            showToast("没有可回退的格位操作")
            return
        }
        val prev = stack.removeLast()
        _boxUndoCounts.value = boxUndoStacks.mapValues { it.value.size }
        updateBoxes { list -> list.map { if (it.id == boxId) prev else it } }
        showToast("已回退上一步格位调整 (${prev.gridRows}×${prev.gridCols})")
    }

    fun mergeBoxCellRight(boxId: String, cellId: String) {
        pushBoxUndoSnapshot(boxId)
        updateBoxes { list -> list.map { if (it.id == boxId) it.mergeRight(cellId) else it } }
    }

    fun mergeBoxCellDown(boxId: String, cellId: String) {
        pushBoxUndoSnapshot(boxId)
        updateBoxes { list -> list.map { if (it.id == boxId) it.mergeDown(cellId) else it } }
    }

    fun splitBoxCell(boxId: String, cellId: String) {
        pushBoxUndoSnapshot(boxId)
        updateBoxes { list -> list.map { if (it.id == boxId) it.splitCell(cellId) else it } }
    }

    fun renameBoxCell(boxId: String, cellId: String, newLabel: String) {
        pushBoxUndoSnapshot(boxId)
        updateBoxes { list -> list.map { if (it.id == boxId) it.renameCell(cellId, newLabel) else it } }
    }

    fun addRowToBox(boxId: String) {
        pushBoxUndoSnapshot(boxId)
        updateBoxes { list -> list.map { if (it.id == boxId) it.addRow() else it } }
        showToast("已新增一行")
    }

    fun addColumnToBox(boxId: String) {
        pushBoxUndoSnapshot(boxId)
        updateBoxes { list -> list.map { if (it.id == boxId) it.addColumn() else it } }
        showToast("已新增一列")
    }

    fun removeRowFromBox(boxId: String) {
        val current = _storageBoxes.value.firstOrNull { it.id == boxId } ?: return
        if (current.gridRows <= 1) {
            showToast("至少需要保留 1 行")
            return
        }
        pushBoxUndoSnapshot(boxId)
        var relocated = 0
        updateBoxes { list ->
            list.map {
                if (it.id == boxId) {
                    val (next, moved) = it.removeRow()
                    relocated = moved
                    next
                } else it
            }
        }
        showToast(if (relocated > 0) "已删一行（$relocated 种物料已迁入上方相邻格）" else "已删除最后一行")
    }

    fun removeColumnFromBox(boxId: String) {
        val current = _storageBoxes.value.firstOrNull { it.id == boxId } ?: return
        if (current.gridCols <= 1) {
            showToast("至少需要保留 1 列")
            return
        }
        pushBoxUndoSnapshot(boxId)
        var relocated = 0
        updateBoxes { list ->
            list.map {
                if (it.id == boxId) {
                    val (next, moved) = it.removeColumn()
                    relocated = moved
                    next
                } else it
            }
        }
        showToast(if (relocated > 0) "已删一列（$relocated 种物料已迁入左侧相邻格）" else "已删除最后一列")
    }

    fun setBoxCodeRotation(boxId: String, rotationDeg: Int) {
        updateBoxes { list ->
            list.map {
                if (it.id == boxId) {
                    it.copy(
                        codeRotationDeg = rotationDeg,
                        boxTemplate = it.boxTemplate.copy(codeRotationDeg = rotationDeg)
                    )
                } else it
            }
        }
    }

    fun setBoxMaterialCutLines(boxId: String, showCutLines: Boolean) {
        updateBoxes { list ->
            list.map {
                if (it.id == boxId) {
                    it.copy(materialTemplate = it.materialTemplate.copy(showCutLines = showCutLines))
                } else it
            }
        }
        if (_selectedBoxIdForLcsc.value == boxId) {
            val nextTpl = _lcscSheet.value.template.copy(showCutLines = showCutLines)
            _lcscSheet.value = _lcscSheet.value.copy(template = nextTpl)
        }
    }

    fun renumberBoxCells(boxId: String, numericLabels: Boolean) {
        pushBoxUndoSnapshot(boxId)
        updateBoxes { list ->
            list.map { if (it.id == boxId) it.renumberCells(numericLabels) else it }
        }
        showToast("已按「从上到下，从左到右」重新编号")
    }

    fun redefineStorageBox(
        boxId: String,
        newName: String,
        newBoxCode: String,
        newRows: Int,
        newCols: Int,
        useNumericLabels: Boolean,
        keepMergedBigCells: Boolean,
        newBoxTemplate: BoxLabelTemplate? = null,
        newMaterialTemplate: MaterialLabelTemplate? = null
    ) {
        pushBoxUndoSnapshot(boxId)
        var relocated = 0
        var updatedBox: StorageBox? = null
        updateBoxes { list ->
            list.map { box ->
                if (box.id != boxId) box
                else {
                    val (next, moved) = box.redefine(
                        newName = newName,
                        newBoxCode = newBoxCode,
                        newRows = newRows,
                        newCols = newCols,
                        newUseNumericLabels = useNumericLabels,
                        keepMergedBigCells = keepMergedBigCells,
                        newBoxTemplate = newBoxTemplate ?: box.boxTemplate,
                        newMaterialTemplate = newMaterialTemplate ?: box.materialTemplate
                    )
                    relocated = moved
                    updatedBox = next
                    next
                }
            }
        }

        // Sync active material sheet template & any staged slots referencing this box
        val finalBox = updatedBox
        if (finalBox != null) {
            if (_selectedBoxIdForLcsc.value == finalBox.id) {
                _lcscSheet.value = _lcscSheet.value.applyTemplate(finalBox.materialTemplate)
                val maxIdx = (_lcscSheet.value.slotCount - 1).coerceAtLeast(0)
                if (_activeQuadSlotIndex.value > maxIdx) _activeQuadSlotIndex.value = 0
            }
            _lcscSheet.value = _lcscSheet.value.copy(
                slots = _lcscSheet.value.normalizedSlots().map { slot ->
                    if (slot?.boxId != boxId) slot
                    else {
                        val matchedCell = finalBox.findCellById(slot.cellId)
                            ?: finalBox.cells.firstOrNull { c -> c.items.any { it.pm.equals(slot.pm, ignoreCase = true) } }
                        slot.copy(
                            boxName = finalBox.name,
                            boxCode = finalBox.boxCode,
                            cellId = matchedCell?.id ?: slot.cellId,
                            slotLabel = matchedCell?.label ?: slot.slotLabel
                        )
                    }
                }
            )
            val totalMat = finalBox.totalMaterialsCount
            val msg = if (relocated > 0) {
                "已重定义为 ${finalBox.gridRows}×${finalBox.gridCols}，保留全部 $totalMat 种物料（$relocated 种越界物料已迁入相邻格）"
            } else {
                "已重定义为 ${finalBox.gridRows}×${finalBox.gridCols}，完整保留全部 $totalMat 种物料"
            }
            showToast(msg)
        }
    }

    fun addMaterialToBoxCell(boxId: String, cellId: String, pm: String, pc: String = "", note: String = "") {
        updateBoxes { list -> list.map { if (it.id == boxId) it.addOrUpdateMaterial(cellId, pm, pc, note) else it } }
    }

    fun removeMaterialFromBoxCell(boxId: String, cellId: String, materialId: String) {
        val box = _storageBoxes.value.firstOrNull { it.id == boxId }
        val cell = box?.findCellById(cellId)
        val removed = cell?.items?.firstOrNull { it.id == materialId }
        updateBoxes { list -> list.map { if (it.id == boxId) it.removeMaterial(cellId, materialId) else it } }
        if (box != null && cell != null && removed != null) {
            updateRecycleBin { bin ->
                val entry = DeletedMaterialEntry(
                    material = removed,
                    sourceBoxId = box.id,
                    sourceBoxName = box.name,
                    sourceBoxCode = box.boxCode,
                    sourceCellId = cell.id,
                    sourceCellLabel = cell.label
                )
                bin.copy(
                    deletedMaterials = listOf(entry) + bin.deletedMaterials.filterNot {
                        it.material.id == removed.id && it.sourceCellId == cell.id
                    }
                )
            }
        }
        showToast("已标灰移出并存入回收站（可一键恢复）")
    }

    fun restoreArchivedMaterialFromBoxCell(boxId: String, cellId: String, materialId: String) {
        updateBoxes { list -> list.map { if (it.id == boxId) it.restoreArchivedMaterial(cellId, materialId) else it } }
        updateRecycleBin { bin ->
            bin.copy(
                deletedMaterials = bin.deletedMaterials.filterNot {
                    it.material.id == materialId && it.sourceBoxId == boxId && it.sourceCellId == cellId
                }
            )
        }
        showToast("已恢复原物料到该格位")
    }

    fun clearArchivedMaterialsFromBoxCell(boxId: String, cellId: String) {
        updateBoxes { list -> list.map { if (it.id == boxId) it.clearArchivedMaterials(cellId) else it } }
        showToast("已彻底清除原物料记录")
    }

    // ==================== Recycle Bin Restore & Conflict Resolution ====================

    private fun updateRecycleBin(transform: (RecycleBinState) -> RecycleBinState) {
        val next = transform(_recycleBin.value)
        _recycleBin.value = next
        viewModelScope.launch(Dispatchers.IO) { recycleBinRepo.save(next) }
    }

    fun restoreDeletedBoxDirect(entryId: String) {
        val entry = _recycleBin.value.deletedBoxes.firstOrNull { it.id == entryId } ?: return
        val restored = entry.box.copy(updatedAt = System.currentTimeMillis())
        updateBoxes { listOf(restored) + it }
        updateRecycleBin { bin ->
            bin.copy(deletedBoxes = bin.deletedBoxes.filterNot { it.id == entryId })
        }
        showToast("已恢复物料盒「${restored.name}」(${restored.boxCode})")
    }

    fun restoreDeletedBoxWithResolution(
        entryId: String,
        resolution: BoxConflictResolution,
        customNewCode: String? = null
    ) {
        val entry = _recycleBin.value.deletedBoxes.firstOrNull { it.id == entryId } ?: return
        val incomingBox = entry.box
        val existingConflict = _storageBoxes.value.firstOrNull {
            it.boxCode.equals(incomingBox.boxCode, ignoreCase = true)
        }

        when (resolution) {
            BoxConflictResolution.MERGE_INTO_EXISTING -> {
                val merged = BackupManager.mergeBoxes(_storageBoxes.value, listOf(incomingBox))
                updateBoxes { merged }
                updateRecycleBin { bin ->
                    bin.copy(deletedBoxes = bin.deletedBoxes.filterNot { it.id == entryId })
                }
                showToast("已合并恢复到现有盒子「${existingConflict?.name ?: incomingBox.name}」")
            }
            BoxConflictResolution.RENAME_AS_NEW -> {
                val newCode = customNewCode?.trim()?.takeIf { it.isNotEmpty() }
                    ?.takeIf { cand -> _storageBoxes.value.none { it.boxCode.equals(cand, ignoreCase = true) } }
                    ?: RecycleBinConflictChecker.generateUniqueBoxCode(incomingBox.boxCode, _storageBoxes.value)
                val renamed = incomingBox.copy(
                    id = UUID.randomUUID().toString(),
                    boxCode = newCode,
                    name = if (_storageBoxes.value.any { it.name == incomingBox.name }) "${incomingBox.name} (恢复)" else incomingBox.name,
                    updatedAt = System.currentTimeMillis()
                )
                updateBoxes { listOf(renamed) + it }
                updateRecycleBin { bin ->
                    bin.copy(deletedBoxes = bin.deletedBoxes.filterNot { it.id == entryId })
                }
                showToast("已以新编号「$newCode」恢复为独立物料盒")
            }
            BoxConflictResolution.OVERWRITE_EXISTING -> {
                val restored = incomingBox.copy(updatedAt = System.currentTimeMillis())
                updateBoxes { list ->
                    listOf(restored) + list.filterNot { it.boxCode.equals(incomingBox.boxCode, ignoreCase = true) }
                }
                updateRecycleBin { bin ->
                    val remaining = bin.deletedBoxes.filterNot { it.id == entryId }
                    val archivedOld = if (existingConflict != null) {
                        listOf(DeletedBoxEntry(box = existingConflict)) + remaining
                    } else remaining
                    bin.copy(deletedBoxes = archivedOld)
                }
                showToast("已覆盖恢复「${restored.name}」，原同编号盒子已安全移入回收站")
            }
        }
    }

    fun restoreDeletedMaterialToLocation(
        entryId: String,
        targetBoxId: String,
        targetCellId: String,
        replaceExistingInCell: Boolean = false
    ) {
        val entry = _recycleBin.value.deletedMaterials.firstOrNull { it.id == entryId } ?: return
        val box = _storageBoxes.value.firstOrNull { it.id == targetBoxId } ?: run {
            showToast("目标物料盒不存在")
            return
        }
        val cell = box.findCellById(targetCellId) ?: run {
            showToast("目标格位不存在")
            return
        }

        val displacedEntries = ArrayList<DeletedMaterialEntry>()
        updateBoxes { list ->
            list.map { b ->
                if (b.id != targetBoxId) b
                else {
                    var nextBox = b
                    if (replaceExistingInCell) {
                        val existingItems = b.findCellById(targetCellId)?.items.orEmpty()
                        existingItems.forEach { oldItem ->
                            if (!oldItem.pm.equals(entry.material.pm, ignoreCase = true)) {
                                displacedEntries.add(
                                    DeletedMaterialEntry(
                                        material = oldItem,
                                        sourceBoxId = b.id,
                                        sourceBoxName = b.name,
                                        sourceBoxCode = b.boxCode,
                                        sourceCellId = cell.id,
                                        sourceCellLabel = cell.label
                                    )
                                )
                            }
                            nextBox = nextBox.removeMaterial(targetCellId, oldItem.id)
                        }
                    }
                    nextBox.addOrUpdateMaterial(
                        cellId = targetCellId,
                        pm = entry.material.pm,
                        pc = entry.material.pc,
                        note = entry.material.note
                    )
                }
            }
        }

        updateRecycleBin { bin ->
            bin.copy(
                deletedMaterials = displacedEntries + bin.deletedMaterials.filterNot { it.id == entryId }
            )
        }
        val extra = if (displacedEntries.isNotEmpty()) "（原格位物料已移入回收站）" else ""
        showToast("已恢复「${entry.material.pm}」到 ${box.name} · 格 ${cell.label}$extra")
    }

    fun restoreDeletedMaterialAlongWithBox(matEntryId: String, boxEntryId: String) {
        val matEntry = _recycleBin.value.deletedMaterials.firstOrNull { it.id == matEntryId } ?: return
        val boxEntry = _recycleBin.value.deletedBoxes.firstOrNull { it.id == boxEntryId } ?: return
        val conflict = _storageBoxes.value.any { it.boxCode.equals(boxEntry.box.boxCode, ignoreCase = true) }
        val finalCode = if (conflict) {
            RecycleBinConflictChecker.generateUniqueBoxCode(boxEntry.box.boxCode, _storageBoxes.value)
        } else boxEntry.box.boxCode
        var restoredBox = boxEntry.box.copy(
            id = if (conflict) UUID.randomUUID().toString() else boxEntry.box.id,
            boxCode = finalCode,
            updatedAt = System.currentTimeMillis()
        )
        val targetCell = restoredBox.findCellById(matEntry.sourceCellId)
            ?: restoredBox.findCellByLabel(matEntry.sourceCellLabel)
            ?: restoredBox.sortedCells().firstOrNull()
        if (targetCell != null) {
            restoredBox = restoredBox.addOrUpdateMaterial(
                cellId = targetCell.id,
                pm = matEntry.material.pm,
                pc = matEntry.material.pc,
                note = matEntry.material.note
            )
        }
        updateBoxes { listOf(restoredBox) + it }
        updateRecycleBin { bin ->
            bin.copy(
                deletedBoxes = bin.deletedBoxes.filterNot { it.id == boxEntryId },
                deletedMaterials = bin.deletedMaterials.filterNot { it.id == matEntryId }
            )
        }
        showToast("已恢复原盒子「${restoredBox.name}」($finalCode) 及物料「${matEntry.material.pm}」")
    }

    fun permanentlyDeleteBoxFromBin(entryId: String) {
        updateRecycleBin { bin ->
            bin.copy(deletedBoxes = bin.deletedBoxes.filterNot { it.id == entryId })
        }
        showToast("已彻底删除该物料盒")
    }

    fun permanentlyDeleteMaterialFromBin(entryId: String) {
        val entry = _recycleBin.value.deletedMaterials.firstOrNull { it.id == entryId }
        updateRecycleBin { bin ->
            bin.copy(deletedMaterials = bin.deletedMaterials.filterNot { it.id == entryId })
        }
        // Also clear matching gray archived record if still on that cell
        if (entry != null) {
            updateBoxes { list ->
                list.map { b ->
                    if (b.id != entry.sourceBoxId) b
                    else b.copy(
                        cells = b.cells.map { c ->
                            if (c.id != entry.sourceCellId) c
                            else c.copy(archivedItems = c.archivedItems.filterNot { it.id == entry.material.id })
                        }
                    )
                }
            }
        }
        showToast("已彻底删除该物料记录")
    }

    fun restoreDeletedPcbDirect(entryId: String) {
        val entry = _recycleBin.value.deletedPcbs.firstOrNull { it.id == entryId } ?: return
        val restored = entry.board.copy(importedAt = System.currentTimeMillis())
        _pcbBoards.value = listOf(restored) + _pcbBoards.value
        _activePcbId.value = restored.id
        viewModelScope.launch(Dispatchers.IO) { pcbRepo.save(restored) }
        updateRecycleBin { bin ->
            bin.copy(deletedPcbs = bin.deletedPcbs.filterNot { it.id == entryId })
        }
        showToast("已恢复 PCB「${restored.title}」")
    }

    fun restoreDeletedPcbWithResolution(entryId: String, resolution: PcbConflictResolution) {
        val entry = _recycleBin.value.deletedPcbs.firstOrNull { it.id == entryId } ?: return
        val incoming = entry.board
        val existingConflict = _pcbBoards.value.firstOrNull {
            it.id == incoming.id || it.title.equals(incoming.title, ignoreCase = true)
        }

        when (resolution) {
            PcbConflictResolution.MERGE_SOLDER_PROGRESS -> {
                if (existingConflict != null) {
                    val merged = existingConflict.copy(
                        solderedIds = existingConflict.solderedIds + incoming.solderedIds
                    )
                    _pcbBoards.value = _pcbBoards.value.map { if (it.id == merged.id) merged else it }
                    _activePcbId.value = merged.id
                    viewModelScope.launch(Dispatchers.IO) { pcbRepo.save(merged) }
                    updateRecycleBin { bin ->
                        bin.copy(deletedPcbs = bin.deletedPcbs.filterNot { it.id == entryId })
                    }
                    showToast("已将焊接进度合并到现有 PCB「${merged.title}」")
                } else {
                    restoreDeletedPcbDirect(entryId)
                }
            }
            PcbConflictResolution.RESTORE_AS_COPY -> {
                val copyTitle = if (_pcbBoards.value.any { it.title.equals(incoming.title, ignoreCase = true) }) {
                    "${incoming.title} (恢复)"
                } else incoming.title
                val restored = incoming.copy(
                    id = UUID.randomUUID().toString(),
                    title = copyTitle,
                    importedAt = System.currentTimeMillis()
                )
                _pcbBoards.value = listOf(restored) + _pcbBoards.value
                _activePcbId.value = restored.id
                viewModelScope.launch(Dispatchers.IO) { pcbRepo.save(restored) }
                updateRecycleBin { bin ->
                    bin.copy(deletedPcbs = bin.deletedPcbs.filterNot { it.id == entryId })
                }
                showToast("已另存副本恢复「$copyTitle」")
            }
            PcbConflictResolution.OVERWRITE_EXISTING -> {
                val restored = incoming.copy(importedAt = System.currentTimeMillis())
                _pcbBoards.value = listOf(restored) + _pcbBoards.value.filterNot {
                    it.id == existingConflict?.id
                }
                _activePcbId.value = restored.id
                viewModelScope.launch(Dispatchers.IO) {
                    if (existingConflict != null && existingConflict.id != restored.id) {
                        pcbRepo.delete(existingConflict.id)
                    }
                    pcbRepo.save(restored)
                }
                updateRecycleBin { bin ->
                    val remaining = bin.deletedPcbs.filterNot { it.id == entryId }
                    val nextPcbs = if (existingConflict != null) {
                        listOf(DeletedPcbEntry(board = existingConflict)) + remaining
                    } else remaining
                    bin.copy(deletedPcbs = nextPcbs)
                }
                showToast("已覆盖恢复 PCB「${restored.title}」，原 PCB 已移入回收站")
            }
        }
    }

    fun permanentlyDeletePcbFromBin(entryId: String) {
        updateRecycleBin { bin ->
            bin.copy(deletedPcbs = bin.deletedPcbs.filterNot { it.id == entryId })
        }
        showToast("已彻底删除该 PCB 项目")
    }

    fun emptyRecycleBin() {
        updateRecycleBin { RecycleBinState() }
        // Clear all gray archived ghosts across boxes when user explicitly empties trash
        updateBoxes { list ->
            list.map { b ->
                b.copy(cells = b.cells.map { c -> c.copy(archivedItems = emptyList()) })
            }
        }
        showToast("已清空回收站")
    }

    /**
     * Assigns a material into one of the 4 quadrants (0..3) of the 40x30mm "立创物料" sheet
     * AND automatically records it into the selected box cell so scanning the box QR reveals it!
     */
    fun assignLcscSlot(
        slotIndex: Int,
        pm: String,
        pc: String = "",
        boxId: String,
        cellId: String,
        autoAdvance: Boolean = true
    ) {
        val cleanPm = pm.trim()
        if (cleanPm.isEmpty()) {
            showToast("请先扫描或输入物料型号 pm")
            return
        }
        val box = _storageBoxes.value.firstOrNull { it.id == boxId } ?: run {
            showToast("请先选择或创建一个存储盒子")
            return
        }
        val cell = box.findCellById(cellId) ?: run {
            showToast("请在盒子网格中选择一个格子")
            return
        }

        // 1. Automatically record material into this box cell in local storage
        addMaterialToBoxCell(box.id, cell.id, cleanPm, pc)

        // 2. Ensure sheet uses this box's material template, then place into slot
        if (_lcscSheet.value.template != box.materialTemplate) {
            _lcscSheet.value = _lcscSheet.value.applyTemplate(box.materialTemplate)
        }
        val safeIdx = slotIndex.coerceIn(0, (_lcscSheet.value.slotCount - 1).coerceAtLeast(0))
        val entry = LcscMaterialSlot(
            pm = cleanPm,
            pc = pc,
            boxId = box.id,
            boxCode = box.boxCode,
            boxName = box.name,
            cellId = cell.id,
            slotLabel = cell.label
        )
        _lcscSheet.value = _lcscSheet.value.withSlot(safeIdx, entry)
        showToast("已写入第 ${safeIdx + 1} 格 · 存入 ${box.boxCode}/${cell.label}")

        if (autoAdvance) {
            val nextEmpty = _lcscSheet.value.normalizedSlots().indexOfFirst { it == null }
            if (nextEmpty in 0 until _lcscSheet.value.slotCount) {
                _activeQuadSlotIndex.value = nextEmpty
            }
        }
    }

    fun clearLcscSlot(index: Int) {
        _lcscSheet.value = _lcscSheet.value.withSlot(index, null)
    }

    fun clearAllLcscSlots() {
        _lcscSheet.value = _lcscSheet.value.clearAll()
        _activeQuadSlotIndex.value = 0
        showToast("已清空当前待打印槽位")
    }

    fun toggleLcscCutLines() {
        val next = !_lcscSheet.value.showCutLines
        _lcscSheet.value = _lcscSheet.value.copy(
            showCutLines = next,
            template = _lcscSheet.value.template.copy(showCutLines = next)
        )
        val boxId = _selectedBoxIdForLcsc.value
        if (boxId != null) {
            updateBoxes { list ->
                list.map { b ->
                    if (b.id == boxId) b.copy(materialTemplate = b.materialTemplate.copy(showCutLines = next))
                    else b
                }
            }
        }
    }

    fun toggleLcscRotateText() {
        val next = !_lcscSheet.value.rotatePmText
        _lcscSheet.value = _lcscSheet.value.copy(
            rotatePmText = next,
            template = _lcscSheet.value.template.copy(rotatePmText = next)
        )
        val boxId = _selectedBoxIdForLcsc.value
        if (boxId != null) {
            updateBoxes { list ->
                list.map { b ->
                    if (b.id == boxId) b.copy(materialTemplate = b.materialTemplate.copy(rotatePmText = next))
                    else b
                }
            }
        }
    }

    fun sendLcscSheetToPrint() {
        if (_lcscSheet.value.filledCount == 0) {
            showToast("请至少录入 1 个物料再打印")
            return
        }
        _lastPrintWasLcscQuad.value = true
        _document.value = _lcscSheet.value.toLabelDocument()
        _showPrintSheet.value = true
    }

    fun sendBoxQrToPrint(box: StorageBox) {
        _lastPrintWasLcscQuad.value = false
        _document.value = box.toBoxQrDocument()
        _showPrintSheet.value = true
    }

    fun sendEditorDocToPrint() {
        _lastPrintWasLcscQuad.value = false
        _showPrintSheet.value = true
    }

    /**
     * One-tap from Box Detail Sheet: selects this box, automatically switches to its MaterialLabelTemplate,
     * and queues the stored material into the next empty slot!
     */
    fun queueStoredMaterialToLcscSheet(box: StorageBox, cellId: String, pm: String, pc: String = "") {
        val cell = box.findCellById(cellId) ?: return
        selectBoxForLcsc(box.id)
        val normalized = _lcscSheet.value.normalizedSlots()
        val count = _lcscSheet.value.slotCount
        val targetIdx = normalized.indexOfFirst { it == null }.let {
            if (it in 0 until count) it else _activeQuadSlotIndex.value.coerceIn(0, (count - 1).coerceAtLeast(0))
        }
        val entry = LcscMaterialSlot(
            pm = pm,
            pc = pc,
            boxId = box.id,
            boxCode = box.boxCode,
            boxName = box.name,
            cellId = cell.id,
            slotLabel = cell.label
        )
        _lcscSheet.value = _lcscSheet.value.withSlot(targetIdx, entry)
        val nextEmpty = _lcscSheet.value.normalizedSlots().indexOfFirst { it == null }
        if (nextEmpty in 0 until count) _activeQuadSlotIndex.value = nextEmpty
        showToast("已按「${box.name}」模板加入第 ${targetIdx + 1} 格待打印（${_lcscSheet.value.filledCount}/$count）")
    }

    fun updateStoredMaterialMeta(boxId: String, cellId: String, materialId: String, newPm: String, newPc: String, newNote: String) {
        val cleanPm = newPm.trim()
        if (cleanPm.isEmpty()) return
        updateBoxes { list ->
            list.map { box ->
                if (box.id != boxId) box
                else box.copy(
                    cells = box.cells.map { cell ->
                        if (cell.id != cellId) cell
                        else cell.copy(
                            items = cell.items.map { item ->
                                if (item.id != materialId) item
                                else item.copy(
                                    pm = cleanPm,
                                    pc = newPc.trim(),
                                    note = newNote.trim(),
                                    updatedAt = System.currentTimeMillis()
                                )
                            }
                        )
                    },
                    updatedAt = System.currentTimeMillis()
                )
            }
        }
        showToast("已更新物料信息")
    }

    fun nudgeSelectedElement(dxMm: Float, dyMm: Float) {
        val id = _selectedElementId.value ?: return
        val doc = _document.value
        updateElement(id) { el ->
            el.moveTo(
                (el.xMm + dxMm).coerceIn(-3f, doc.widthMm - el.wMm + 3f),
                (el.yMm + dyMm).coerceIn(-3f, doc.heightMm - el.hMm + 3f)
            )
        }
    }

    /**
     * Handles scanning a Box QR (`{box:BOX01}`) or Material QR (`{pm:...,box:BOX01,slot:A1}`)
     * to immediately inspect all materials stored inside that box.
     */
    fun handleLookupScan(raw: String): Boolean {
        val parsed = LcscQrCodec.parse(raw)
        val candidateCode = parsed.boxCode ?: raw.trim()
        val box = _storageBoxes.value.firstOrNull {
            it.boxCode.equals(candidateCode, ignoreCase = true)
        }
        if (box == null) {
            showToast("未找到编号为「$candidateCode」的物料盒")
            return false
        }
        val highlightCell = parsed.slotLabel?.let { box.findCellByLabel(it)?.id }
        _inspectedBoxId.value = box.id
        _highlightedCellId.value = highlightCell
        val detail = if (highlightCell != null) "（定位到格位 ${parsed.slotLabel}）" else "（共 ${box.totalMaterialsCount} 种物料）"
        showToast("已打开「${box.name}」$detail")
        return true
    }

    // ==================== Data Export (Share to WeChat/QQ) & Import ====================

    private fun buildCurrentBackup(selection: BackupSelection = BackupSelection()): AppBackupBundle {
        val cookie = if (selection.includeJlcSession) readJlcCookie().takeIf { it.isNotBlank() } else null
        val jlcName = if (cookie != null) readJlcUserName() else null
        return AppBackupBundle(
            exportedAt = System.currentTimeMillis(),
            boxes = if (selection.includeBoxes) _storageBoxes.value else emptyList(),
            userTemplates = if (selection.includeTemplates) _userTemplates.value else emptyList(),
            pcbBoards = if (selection.includePcbs) _pcbBoards.value else emptyList(),
            recycleBin = if (selection.includeRecycleBin) _recycleBin.value else RecycleBinState(),
            jlcCookie = cookie,
            jlcUserName = jlcName
        )
    }

    fun exportAndShareBackup() {
        val bundle = buildCurrentBackup()
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    BackupManager.exportAndShareFile(getApplication(), bundle)
                }
            }.onFailure { e ->
                showToast("导出分享失败：${e.message}")
            }
        }
    }

    fun exportBackupToUri(uri: Uri) {
        val bundle = buildCurrentBackup()
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    BackupManager.writeBackupToUri(getApplication(), uri, bundle)
                }
            }.onSuccess {
                val extras = buildList {
                    add("${bundle.boxes.size} 盒(${bundle.totalMaterialsCount}料)")
                    if (bundle.pcbBoards.isNotEmpty()) add("${bundle.pcbBoards.size} PCB")
                    if (bundle.recycleBinCount > 0) add("回收站 ${bundle.recycleBinCount} 项")
                    if (bundle.hasJlcSession) add("含立创登录")
                }.joinToString(" · ")
                showToast("已导出：$extras")
            }.onFailure { e ->
                showToast("导出文件失败：${e.message}")
            }
        }
    }

    fun loadBackupForImportPreview(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    BackupManager.readBackupFromUri(getApplication(), uri)
                }
            }.onSuccess { bundle ->
                _pendingImportBundle.value = bundle
            }.onFailure { e ->
                showToast("解析备份文件失败：${e.message}")
            }
        }
    }

    fun confirmImportBackup(
        strategy: ImportStrategy,
        selection: BackupSelection = BackupSelection()
    ) {
        val bundle = _pendingImportBundle.value ?: return
        val summaryParts = ArrayList<String>()

        if (selection.includeBoxes && bundle.boxes.isNotEmpty()) {
            val nextBoxes = when (strategy) {
                ImportStrategy.MERGE -> BackupManager.mergeBoxes(_storageBoxes.value, bundle.boxes)
                ImportStrategy.REPLACE -> bundle.boxes
            }
            updateBoxes { nextBoxes }
            summaryParts.add("${nextBoxes.size} 盒(${nextBoxes.sumOf { it.totalMaterialsCount }}料)")
        }

        if (selection.includeTemplates && bundle.userTemplates.isNotEmpty()) {
            val nextTemplates = when (strategy) {
                ImportStrategy.MERGE -> BackupManager.mergeTemplates(_userTemplates.value, bundle.userTemplates)
                ImportStrategy.REPLACE -> bundle.userTemplates
            }
            _userTemplates.value = templateRepo.replaceAllUserTemplates(nextTemplates)
            summaryParts.add("${nextTemplates.size} 模板")
        }

        if (selection.includePcbs && bundle.pcbBoards.isNotEmpty()) {
            val oldBoards = _pcbBoards.value
            val nextBoards = when (strategy) {
                ImportStrategy.MERGE -> BackupManager.mergePcbBoards(oldBoards, bundle.pcbBoards)
                ImportStrategy.REPLACE -> bundle.pcbBoards.sortedByDescending { it.importedAt }
            }
            _pcbBoards.value = nextBoards
            if (_activePcbId.value == null || nextBoards.none { it.id == _activePcbId.value }) {
                _activePcbId.value = nextBoards.firstOrNull()?.id
            }
            viewModelScope.launch(Dispatchers.IO) {
                if (strategy == ImportStrategy.REPLACE) {
                    val keepIds = nextBoards.map { it.id }.toSet()
                    oldBoards.filterNot { it.id in keepIds }.forEach { pcbRepo.delete(it.id) }
                }
                nextBoards.forEach { pcbRepo.save(it) }
            }
            summaryParts.add("${nextBoards.size} PCB")
        }

        if (selection.includeRecycleBin && bundle.recycleBin.totalCount > 0) {
            updateRecycleBin { local -> BackupManager.mergeRecycleBin(local, bundle.recycleBin) }
            summaryParts.add("回收站 ${bundle.recycleBin.totalCount} 项")
        }

        if (selection.includeJlcSession && !bundle.jlcCookie.isNullOrBlank()) {
            restoreSyncedJlcSession(bundle.jlcCookie, bundle.jlcUserName.orEmpty())
            summaryParts.add("嘉立创登录态")
        }

        _pendingImportBundle.value = null
        val modeLabel = if (strategy == ImportStrategy.MERGE) "合并导入" else "覆盖恢复"
        showToast("${modeLabel}完成：${summaryParts.joinToString(" · ").ifBlank { "无变更" }}")
    }

    fun dismissImportPreview() {
        _pendingImportBundle.value = null
    }

    fun toggleThermalPreview() {
        _simulateThermalPreview.value = !_simulateThermalPreview.value
    }

    fun selectElement(id: String?) {
        _selectedElementId.value = id
    }

    fun updateDocumentName(name: String) {
        commitDocument(recordUndo = false) { it.copy(name = name) }
    }

    fun setLabelSize(widthMm: Float, heightMm: Float) {
        commitDocument { doc ->
            doc.copy(
                widthMm = widthMm.coerceIn(12f, 50f),
                heightMm = heightMm.coerceIn(10f, 150f)
            )
        }
    }

    fun createBlankLabel(widthMm: Float = 50f, heightMm: Float = 30f) {
        val doc = LabelDocument(
            name = "新建标签",
            widthMm = widthMm,
            heightMm = heightMm,
            elements = listOf(
                TextElement(
                    xMm = 4f,
                    yMm = (heightMm - 8f) / 2f,
                    wMm = (widthMm - 8f).coerceAtLeast(12f),
                    hMm = 8f,
                    text = "轻印 Pro 标签",
                    fontSizePt = 12f,
                    bold = true,
                    align = TextAlignMode.CENTER
                )
            )
        )
        pushHistory(_document.value)
        _document.value = doc
        _selectedElementId.value = doc.elements.first().id
    }

    fun loadTemplate(template: LabelDocument, asCopy: Boolean = false) {
        pushHistory(_document.value)
        val loaded = if (asCopy) {
            template.copy(id = UUID.randomUUID().toString(), name = "${template.name}")
        } else {
            template
        }
        _document.value = loaded
        _selectedElementId.value = null
        showToast("已载入「${loaded.name}」")
    }

    fun saveCurrentAsTemplate(customName: String? = null) {
        val docToSave = _document.value.let { d ->
            if (!customName.isNullOrBlank()) d.copy(name = customName.trim()) else d
        }
        _document.value = docToSave
        _userTemplates.value = templateRepo.saveUserTemplate(docToSave)
        showToast("已保存到我的模板")
    }

    fun deleteUserTemplate(id: String) {
        _userTemplates.value = templateRepo.deleteUserTemplate(id)
        showToast("已删除模板")
    }

    // ==================== Element Add / Edit Actions ====================

    fun addTextElement(initialText: String = "新建文字") {
        val doc = _document.value
        val w = (doc.widthMm * 0.65f).coerceIn(14f, doc.widthMm - 4f)
        val el = TextElement(
            xMm = (doc.widthMm - w) / 2f,
            yMm = (doc.heightMm - 8f) / 2f,
            wMm = w,
            hMm = 8f,
            text = initialText,
            fontSizePt = 11f,
            bold = true
        )
        addElement(el)
    }

    fun addDateTimeElement() {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        addTextElement(now)
    }

    fun addQrElement(content: String = "https://niim.blue") {
        val doc = _document.value
        val side = min(doc.widthMm, doc.heightMm) * 0.56f
        val el = QrCodeElement(
            xMm = (doc.widthMm - side) / 2f,
            yMm = (doc.heightMm - side) / 2f,
            wMm = side.coerceIn(10f, 34f),
            hMm = side.coerceIn(10f, 34f),
            content = content
        )
        addElement(el)
    }

    fun addBarcodeElement() {
        val doc = _document.value
        val w = (doc.widthMm * 0.78f).coerceIn(18f, doc.widthMm - 4f)
        val h = (doc.heightMm * 0.38f).coerceIn(8f, 16f)
        val el = BarcodeElement(
            xMm = (doc.widthMm - w) / 2f,
            yMm = (doc.heightMm - h) / 2f,
            wMm = w,
            hMm = h,
            content = "B2PRO2026"
        )
        addElement(el)
    }

    fun addShapeElement(kind: ShapeKind = ShapeKind.ROUND_RECT) {
        val doc = _document.value
        val el = if (kind == ShapeKind.LINE || kind == ShapeKind.DASHED_LINE) {
            ShapeElement(
                xMm = 3f,
                yMm = doc.heightMm / 2f - 1f,
                wMm = (doc.widthMm - 6f).coerceAtLeast(10f),
                hMm = 2f,
                kind = kind,
                strokeWidthMm = 0.35f
            )
        } else {
            ShapeElement(
                xMm = 2f,
                yMm = 2f,
                wMm = (doc.widthMm - 4f).coerceAtLeast(8f),
                hMm = (doc.heightMm - 4f).coerceAtLeast(8f),
                kind = kind,
                strokeWidthMm = 0.35f
            )
        }
        addElement(el)
    }

    fun addIconElement(icon: LabelIconKind = LabelIconKind.BOX) {
        val doc = _document.value
        val side = min(doc.widthMm, doc.heightMm) * 0.32f
        val el = IconElement(
            xMm = (doc.widthMm - side) / 2f,
            yMm = (doc.heightMm - side) / 2f,
            wMm = side.coerceIn(6f, 18f),
            hMm = side.coerceIn(6f, 18f),
            icon = icon
        )
        addElement(el)
    }

    fun addTableElement() {
        val doc = _document.value
        val el = TableElement(
            xMm = 2.5f,
            yMm = 2.5f,
            wMm = (doc.widthMm - 5f).coerceAtLeast(16f),
            hMm = (doc.heightMm - 5f).coerceAtLeast(12f),
            rows = 3,
            cols = 2,
            cells = listOf("项目", "内容", "编号", "{N}", "日期", TemplateRepository.todayString())
        )
        addElement(el)
    }

    fun addImageFromUri(uri: Uri) {
        viewModelScope.launch {
            val base64AndAspect = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri) ?: return@runCatching null
                    val raw = stream.use { BitmapFactory.decodeStream(it) } ?: return@runCatching null
                    val maxDim = 560
                    val scale = min(maxDim.toFloat() / raw.width, maxDim.toFloat() / raw.height).coerceAtMost(1f)
                    val resized = if (scale < 1f) {
                        Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt().coerceAtLeast(16), (raw.height * scale).toInt().coerceAtLeast(16), true)
                    } else raw
                    val baos = ByteArrayOutputStream()
                    resized.compress(Bitmap.CompressFormat.PNG, 95, baos)
                    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    b64 to (resized.width.toFloat() / resized.height.toFloat())
                }.getOrNull()
            } ?: run {
                showToast("读取图片失败")
                return@launch
            }

            val (b64, aspect) = base64AndAspect
            val doc = _document.value
            val maxW = doc.widthMm * 0.6f
            val maxH = doc.heightMm * 0.75f
            val w: Float
            val h: Float
            if (maxW / aspect <= maxH) {
                w = maxW
                h = maxW / aspect
            } else {
                h = maxH
                w = maxH * aspect
            }
            addElement(
                ImageElement(
                    xMm = (doc.widthMm - w) / 2f,
                    yMm = (doc.heightMm - h) / 2f,
                    wMm = w.coerceAtLeast(8f),
                    hMm = h.coerceAtLeast(8f),
                    imageBase64 = b64,
                    ditherMode = DitherMode.FLOYD_STEINBERG
                )
            )
            showToast("已插入图片，可切换照片抖动或 B2 Pro 灰度")
        }
    }

    private fun addElement(element: LabelElement) {
        commitDocument { doc -> doc.copy(elements = doc.elements + element) }
        _selectedElementId.value = element.id
    }

    fun updateElement(id: String, recordUndo: Boolean = true, transform: (LabelElement) -> LabelElement) {
        commitDocument(recordUndo = recordUndo) { doc ->
            doc.copy(elements = doc.elements.map { if (it.id == id) transform(it) else it })
        }
    }

    fun deleteSelectedElement() {
        val id = _selectedElementId.value ?: return
        commitDocument { doc -> doc.copy(elements = doc.elements.filterNot { it.id == id }) }
        _selectedElementId.value = null
    }

    fun duplicateSelectedElement() {
        val id = _selectedElementId.value ?: return
        val src = _document.value.elements.firstOrNull { it.id == id } ?: return
        val copy = src.duplicate()
        commitDocument { doc -> doc.copy(elements = doc.elements + copy) }
        _selectedElementId.value = copy.id
    }

    fun centerSelectedElement() {
        val id = _selectedElementId.value ?: return
        val doc = _document.value
        updateElement(id) { el ->
            el.moveTo((doc.widthMm - el.wMm) / 2f, (doc.heightMm - el.hMm) / 2f)
        }
    }

    fun bringSelectedToFront() {
        val id = _selectedElementId.value ?: return
        commitDocument { doc ->
            val target = doc.elements.firstOrNull { it.id == id } ?: return@commitDocument doc
            doc.copy(elements = doc.elements.filterNot { it.id == id } + target)
        }
    }

    // ==================== Print Config & Batch ====================

    fun updatePrintConfig(transform: (PrintJobConfig) -> PrintJobConfig) {
        val next = transform(_printConfig.value)
        _printConfig.value = next
        appPrefs.savePrintConfig(next)
    }

    fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
        appPrefs.saveThemeMode(mode)
    }

    fun toggleScanAutoWrite(enabled: Boolean) {
        _scanAutoWrite.value = enabled
        appPrefs.saveScanAutoWrite(enabled)
        showToast(if (enabled) "已开启连扫快录：扫码后自动入格并跳下一格" else "已关闭连扫快录")
    }

    fun updateBatchSpec(transform: (BatchPrintSpec) -> BatchPrintSpec) {
        _batchSpec.value = transform(_batchSpec.value)
    }

    fun ensureSequencePlaceholder() {
        val doc = _document.value
        val hasPlaceholder = doc.elements.any { el ->
            when (el) {
                is TextElement -> el.text.contains("{N}") || el.text.contains("{1}")
                is QrCodeElement -> el.content.contains("{N}") || el.content.contains("{1}")
                is BarcodeElement -> el.content.contains("{N}") || el.content.contains("{1}")
                is TableElement -> el.cells.any { it.contains("{N}") || it.contains("{1}") }
                else -> false
            }
        }
        if (!hasPlaceholder) {
            addTextElement("{N}")
            showToast("已在画布添加 {N} 变量文本框")
        }
    }

    // ==================== Bluetooth & Printing ====================

    fun toggleIncludeAllBle(includeAll: Boolean) {
        _includeAllBle.value = includeAll
        if (isScanning.value) {
            printerClient.startScan(includeAll)
        }
    }

    fun toggleAutoConnectKnown(enabled: Boolean) {
        _autoConnectKnown.value = enabled
        appPrefs.saveAutoConnectKnown(enabled)
        if (enabled) {
            userManuallyDisconnected = false
            showToast("已开启：发现以前连接过的设备将自动连接")
        } else {
            showToast("已关闭自动连接")
        }
    }

    /**
     * Called on app startup when BLE permissions are already granted:
     * briefly scans in the background (up to 10s) and auto-connects the instant a known printer is spotted.
     */
    fun triggerStartupAutoDiscover() {
        if (!_autoConnectKnown.value) return
        if (userManuallyDisconnected) return
        if (knownPrinterAddresses.isEmpty()) return
        if (deviceState.value.status != com.niimprint.b2pro.protocol.ConnectionStatus.DISCONNECTED) return
        if (!printerClient.isBluetoothEnabled()) return

        autoScanTimeoutJob?.cancel()
        printerClient.startScan(includeAll = false)
        autoScanTimeoutJob = viewModelScope.launch {
            kotlinx.coroutines.delay(10_000L)
            if (!_showBluetoothSheet.value && isScanning.value) {
                printerClient.stopScan()
            }
        }
    }

    fun startBleScan() {
        if (!printerClient.isBluetoothEnabled()) {
            showToast("请先在系统设置中打开蓝牙")
            return
        }
        userManuallyDisconnected = false
        printerClient.startScan(_includeAllBle.value)
    }

    fun stopBleScan() = printerClient.stopScan()

    fun connectToPrinter(printer: DiscoveredPrinter) {
        userManuallyDisconnected = false
        autoScanTimeoutJob?.cancel()
        viewModelScope.launch {
            runCatching {
                printerClient.connect(printer)
            }.onSuccess {
                appPrefs.saveLastPrinter(printer.name, printer.address)
                knownPrinterAddresses = appPrefs.loadKnownPrinterAddresses()
                _lastPrinter.value = LastPrinterRecord(printer.name, printer.address)
                showToast("已连接 ${deviceState.value.modelSpec.name}")
                _showBluetoothSheet.value = false
            }.onFailure { e ->
                showToast(e.message ?: "蓝牙连接失败")
            }
        }
    }

    fun reconnectLastPrinter() {
        val last = _lastPrinter.value ?: run {
            _showBluetoothSheet.value = true
            return
        }
        if (!printerClient.isBluetoothEnabled()) {
            showToast("请先在系统设置中打开蓝牙")
            return
        }
        userManuallyDisconnected = false
        autoScanTimeoutJob?.cancel()
        viewModelScope.launch {
            runCatching {
                printerClient.connectByAddress(last.address, last.name)
            }.onSuccess {
                showToast("已一键重连 ${deviceState.value.modelSpec.name}")
                _showBluetoothSheet.value = false
            }.onFailure { e ->
                showToast("重连失败，请确认打印机已开机：${e.message}")
            }
        }
    }

    fun disconnectPrinter() {
        userManuallyDisconnected = true
        autoScanTimeoutJob?.cancel()
        printerClient.stopScan()
        printerClient.disconnect()
        showToast("已断开打印机")
    }

    fun refreshPrinterStatus() {
        viewModelScope.launch {
            runCatching { printerClient.refreshStatus() }
                .onSuccess { showToast("状态已刷新") }
                .onFailure { showToast("状态读取失败") }
        }
    }

    fun printCurrentDocument() {
        val doc = _document.value
        val cfg = _printConfig.value
        viewModelScope.launch {
            runCatching {
                val bmp = withContext(Dispatchers.Default) {
                    val state = deviceState.value
                    LabelRenderer.renderForPrint(
                        doc = doc,
                        dpi = state.modelSpec.dpi,
                        printheadMaxPx = state.printheadWidthPx
                    )
                }
                printerClient.printBitmaps(listOf(bmp), cfg)
            }.onFailure { e ->
                showToast(e.message ?: "打印失败")
            }
        }
    }

    fun printBatchDocuments() {
        val baseDoc = _document.value
        val rows = _batchSpec.value.buildVariableRows()
        if (rows.isEmpty()) {
            showToast("批量打印列表为空")
            return
        }
        _showPrintSheet.value = true
        val cfg = _printConfig.value.copy(copies = 1)
        viewModelScope.launch {
            runCatching {
                val state = deviceState.value
                val bitmaps = withContext(Dispatchers.Default) {
                    rows.map { vars ->
                        val resolved = BatchVariableResolver.resolve(baseDoc, vars)
                        LabelRenderer.renderForPrint(
                            doc = resolved,
                            dpi = state.modelSpec.dpi,
                            printheadMaxPx = state.printheadWidthPx
                        )
                    }
                }
                printerClient.printBitmaps(bitmaps, cfg)
            }.onFailure { e ->
                showToast(e.message ?: "批量打印失败")
            }
        }
    }

    fun cancelPrint() {
        printerClient.requestCancelPrint()
    }

    fun printTestPage() {
        viewModelScope.launch {
            runCatching { printerClient.printTestPage() }
                .onSuccess { showToast("已发送测试页指令") }
                .onFailure { showToast(it.message ?: "发送失败") }
        }
    }

    fun calibrateLabel() {
        viewModelScope.launch {
            runCatching { printerClient.calibrateLabel(_printConfig.value.labelType) }
                .onSuccess { showToast("已触发标签纸定位校准") }
                .onFailure { showToast(it.message ?: "校准失败") }
        }
    }

    fun setAutoShutdownTime(time: AutoShutdownTime) {
        _autoShutdown.value = time
        viewModelScope.launch {
            runCatching { printerClient.setAutoShutdown(time) }
                .onSuccess { showToast("已设置自动关机：${time.labelZh}") }
                .onFailure { showToast(it.message ?: "设置失败") }
        }
    }

    fun togglePrinterSound(enabled: Boolean) {
        _soundEnabled.value = enabled
        viewModelScope.launch {
            runCatching { printerClient.setSoundEnabled(enabled, enabled) }
                .onSuccess { showToast(if (enabled) "已开启蜂鸣提示音" else "已静音打印机") }
                .onFailure { showToast(it.message ?: "设置失败") }
        }
    }

    // =========================================================================
    // EasyEDA Pro (.epro2 / .epro) PCB Viewer, Soldering Progress & Label Bridge
    // =========================================================================

    fun handleIncomingExternalUri(uri: Uri, onOpenPcbTab: () -> Unit) {
        val displayName = queryDisplayName(uri).orEmpty().lowercase()
        val isPcbByName = displayName.endsWith(".epro2") || displayName.endsWith(".epro") ||
            displayName.endsWith(".epru") || displayName.endsWith(".epcb")
        if (isPcbByName) {
            importPcbFromUri(uri, onImported = onOpenPcbTab)
            return
        }
        // Sniff first 4 bytes to distinguish ZIP (.epro2/.epro) vs JSON backup
        viewModelScope.launch {
            val isZipOrPcb = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                        val head = ByteArray(4)
                        val n = stream.read(head)
                        n >= 2 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte()
                    } ?: false
                }.getOrDefault(false)
            }
            if (isZipOrPcb) {
                importPcbFromUri(uri, onImported = onOpenPcbTab)
            } else {
                loadBackupForImportPreview(uri)
            }
        }
    }

    fun importPcbFromUri(uri: Uri, onImported: (() -> Unit)? = null) {
        if (_isImportingPcb.value) return
        _isImportingPcb.value = true
        viewModelScope.launch {
            runCatching {
                val fallbackName = queryDisplayName(uri)
                    ?.substringBeforeLast('.')
                    ?.takeIf { it.isNotBlank() }
                    ?: "嘉立创PCB"
                val board = withContext(Dispatchers.IO) {
                    val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                        it.readBytes()
                    } ?: error("无法读取所选文件")
                    val parsed = EasyEdaPcbParser.parseBytes(bytes, fallbackName)
                    pcbRepo.save(parsed)
                    parsed
                }
                _pcbBoards.value = listOf(board) + _pcbBoards.value
                _activePcbId.value = board.id
                onImported?.invoke()
                showToast("已导入「${board.title}」(${board.components.size} 颗元件 · ${board.sourceFormat.uppercase()})")
            }.onFailure { e ->
                showToast("PCB 解析失败：${e.message ?: "请确认为嘉立创专业版 .epro2 / .epro 文件"}")
            }
            _isImportingPcb.value = false
        }
    }

    fun selectActivePcb(boardId: String) {
        _activePcbId.value = boardId
    }

    fun deletePcbBoard(boardId: String) {
        val target = _pcbBoards.value.firstOrNull { it.id == boardId } ?: return
        viewModelScope.launch(Dispatchers.IO) { pcbRepo.delete(boardId) }
        val next = _pcbBoards.value.filterNot { it.id == boardId }
        _pcbBoards.value = next
        if (_activePcbId.value == boardId) {
            _activePcbId.value = next.firstOrNull()?.id
        }
        updateRecycleBin { bin ->
            bin.copy(deletedPcbs = listOf(DeletedPcbEntry(board = target)) + bin.deletedPcbs)
        }
        showToast("已移入回收站「${target.title}」，可随时恢复")
    }

    fun togglePcbComponentSoldered(boardId: String, componentId: String) {
        updatePcbBoard(boardId) { board ->
            val nextSet = board.solderedIds.toMutableSet()
            if (!nextSet.add(componentId)) nextSet.remove(componentId)
            board.copy(solderedIds = nextSet)
        }
    }

    fun setPcbBomGroupSoldered(boardId: String, componentIds: Collection<String>, soldered: Boolean) {
        updatePcbBoard(boardId) { board ->
            val nextSet = board.solderedIds.toMutableSet()
            if (soldered) nextSet.addAll(componentIds) else nextSet.removeAll(componentIds.toSet())
            board.copy(solderedIds = nextSet)
        }
    }

    fun resetPcbSolderProgress(boardId: String) {
        updatePcbBoard(boardId) { it.copy(solderedIds = emptySet()) }
        showToast("已重置焊接进度")
    }

    fun sendPcbMaterialToLcscSheet(
        pm: String,
        lcscCode: String,
        boxId: String,
        cellId: String,
        alsoSaveToBox: Boolean = true
    ) {
        val cleanPm = pm.trim()
        if (cleanPm.isEmpty()) return
        if (alsoSaveToBox) {
            addMaterialToBoxCell(boxId, cellId, cleanPm, pc = lcscCode)
        }
        val box = _storageBoxes.value.firstOrNull { it.id == boxId } ?: return
        queueStoredMaterialToLcscSheet(box, cellId, cleanPm, lcscCode)
    }

    fun batchQueueMissingPcbMaterialsToBox(
        items: List<Pair<String, String>>, // (pm, lcscCode)
        targetBoxId: String
    ): Int {
        val box0 = _storageBoxes.value.firstOrNull { it.id == targetBoxId } ?: return 0
        selectBoxForLcsc(box0.id)
        val emptyCells = box0.sortedCells().filter { it.items.isEmpty() }.toMutableList()
        val fallbackCells = box0.sortedCells()
        if (fallbackCells.isEmpty()) return 0

        var sheet = _lcscSheet.value.applyTemplate(box0.materialTemplate)
        var queued = 0
        for ((rawPm, rawPc) in items) {
            val pm = rawPm.trim()
            if (pm.isEmpty()) continue
            val targetCell = if (emptyCells.isNotEmpty()) emptyCells.removeAt(0) else fallbackCells[queued % fallbackCells.size]
            addMaterialToBoxCell(box0.id, targetCell.id, pm, pc = rawPc)
            val emptySlotIdx = sheet.normalizedSlots().indexOfFirst { it == null }
            if (emptySlotIdx >= 0) {
                sheet = sheet.withSlot(
                    emptySlotIdx,
                    LcscMaterialSlot(
                        pm = pm,
                        pc = rawPc,
                        boxId = box0.id,
                        boxCode = box0.boxCode,
                        boxName = box0.name,
                        cellId = targetCell.id,
                        slotLabel = targetCell.label
                    )
                )
            }
            queued++
        }
        _lcscSheet.value = sheet
        showToast("已将 $queued 种缺料录入「${box0.name}」并填入立创标签排版")
        return queued
    }

    fun sendPcbAssemblyStickerToPrint(board: PcbBoard, side: PcbViewSide) {
        viewModelScope.launch {
            val doc = withContext(Dispatchers.Default) {
                PcbLabelDocumentBuilder.buildAssemblyStickerDocument(
                    board = board,
                    labelWidthMm = 40f,
                    labelHeightMm = 30f,
                    side = side
                )
            }
            _document.value = doc
            _selectedElementId.value = null
            _showPrintSheet.value = true
        }
    }

    private fun updatePcbBoard(boardId: String, transform: (PcbBoard) -> PcbBoard) {
        var updated: PcbBoard? = null
        _pcbBoards.value = _pcbBoards.value.map { b ->
            if (b.id == boardId) {
                transform(b).also { updated = it }
            } else b
        }
        updated?.let { b ->
            viewModelScope.launch(Dispatchers.IO) { pcbRepo.save(b) }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            getApplication<Application>().contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    // =========================================================================
    // JLC / EasyEDA Pro Cloud Login, Project Sync & PCB Download
    // =========================================================================

    private fun readJlcCookie(): String {
        val webCookie = runCatching {
            CookieManager.getInstance().getCookie(JlcCloudClient.BASE_URL).orEmpty()
        }.getOrDefault("")
        val savedCookie = jlcPrefs.getString("cookie", "").orEmpty()
        return webCookie.ifBlank { savedCookie }
    }

    private fun saveJlcCookie(cookie: String, userName: String? = null) {
        if (cookie.isNotBlank()) {
            val ed = jlcPrefs.edit().putString("cookie", cookie)
            if (!userName.isNullOrBlank()) ed.putString("userName", userName)
            ed.apply()
        }
    }

    private fun readJlcUserName(): String {
        return _jlcCloudState.value.user?.displayName
            ?.takeIf { it.isNotBlank() }
            ?: jlcPrefs.getString("userName", "").orEmpty()
    }

    private fun restoreSyncedJlcSession(cookie: String, userName: String) {
        saveJlcCookie(cookie, userName)
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cookie.split(";").map { it.trim() }.filter { it.contains("=") }.forEach { pair ->
                cm.setCookie(JlcCloudClient.BASE_URL, "$pair; Path=/")
                cm.setCookie("https://lceda.cn", "$pair; Path=/")
            }
            cm.flush()
        }
        viewModelScope.launch {
            val user = withContext(Dispatchers.IO) {
                runCatching { JlcCloudClient.fetchCurrentUser(cookie) }.getOrNull()
            }
            if (user != null) {
                saveJlcCookie(cookie, user.displayName)
                _jlcCloudState.value = _jlcCloudState.value.copy(user = user, errorMessage = null)
            }
        }
    }

    fun openJlcCloudFlow() {
        val existingCookie = readJlcCookie()
        if (existingCookie.isBlank()) {
            _showJlcLoginDialog.value = true
            return
        }
        _jlcCloudState.value = _jlcCloudState.value.copy(
            isCheckingSession = true,
            errorMessage = null
        )
        viewModelScope.launch {
            val user = withContext(Dispatchers.IO) {
                runCatching { JlcCloudClient.fetchCurrentUser(existingCookie) }.getOrNull()
            }
            if (user != null) {
                saveJlcCookie(existingCookie, user.displayName)
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    user = user,
                    isCheckingSession = false,
                    selectedProjectBundle = null
                )
                _showJlcProjectBrowser.value = true
                refreshJlcProjects()
            } else {
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    user = null,
                    isCheckingSession = false
                )
                _showJlcLoginDialog.value = true
            }
        }
    }

    fun dismissJlcLoginDialog() {
        _showJlcLoginDialog.value = false
    }

    fun dismissJlcProjectBrowser() {
        _showJlcProjectBrowser.value = false
    }

    fun onJlcAuthCodeCaptured(code: String, webCookie: String) {
        viewModelScope.launch {
            val user = withContext(Dispatchers.IO) {
                runCatching {
                    val setCookies = JlcCloudClient.exchangeLoginCode(code, webCookie)
                    val cm = runCatching { CookieManager.getInstance() }.getOrNull()
                    setCookies.forEach { sc ->
                        cm?.setCookie(JlcCloudClient.BASE_URL, sc)
                    }
                    cm?.flush()
                    val merged = cm?.getCookie(JlcCloudClient.BASE_URL).orEmpty()
                        .ifBlank {
                            val pairs = setCookies.map { it.substringBefore(';') }.filter { it.contains('=') }
                            (listOf(webCookie) + pairs).filter { it.isNotBlank() }.joinToString("; ")
                        }
                    saveJlcCookie(merged)
                    JlcCloudClient.fetchCurrentUser(merged)
                }.getOrNull()
            }
            if (user != null) {
                saveJlcCookie(readJlcCookie(), user.displayName)
                _showJlcLoginDialog.value = false
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    user = user,
                    selectedProjectBundle = null,
                    errorMessage = null
                )
                _showJlcProjectBrowser.value = true
                showToast("已登录嘉立创：${user.displayName}")
                refreshJlcProjects()
            }
        }
    }

    fun checkJlcCookiesAfterWebLogin(webCookie: String) {
        if (webCookie.isBlank()) {
            showToast("请先完成嘉立创账号登录")
            return
        }
        viewModelScope.launch {
            val user = withContext(Dispatchers.IO) {
                runCatching { JlcCloudClient.fetchCurrentUser(webCookie) }.getOrNull()
            }
            if (user != null) {
                saveJlcCookie(webCookie, user.displayName)
                _showJlcLoginDialog.value = false
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    user = user,
                    selectedProjectBundle = null,
                    errorMessage = null
                )
                _showJlcProjectBrowser.value = true
                showToast("已登录嘉立创：${user.displayName}")
                refreshJlcProjects()
            }
        }
    }

    fun refreshJlcProjects() {
        val cookie = readJlcCookie()
        if (cookie.isBlank()) {
            _showJlcProjectBrowser.value = false
            _showJlcLoginDialog.value = true
            return
        }
        _jlcCloudState.value = _jlcCloudState.value.copy(
            isLoadingProjects = true,
            selectedProjectBundle = null,
            errorMessage = null
        )
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val user = JlcCloudClient.fetchCurrentUser(cookie)
                        ?: throw IllegalStateException("登录状态已过期，请重新登录")
                    val projects = JlcCloudClient.fetchAllProjects(cookie)
                    user to projects
                }
            }.onSuccess { (user, projects) ->
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    user = user,
                    projects = projects,
                    isLoadingProjects = false,
                    errorMessage = null
                )
            }.onFailure { e ->
                val msg = e.message ?: "拉取项目失败"
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    isLoadingProjects = false,
                    errorMessage = msg
                )
                if (msg.contains("登录")) {
                    _showJlcProjectBrowser.value = false
                    _showJlcLoginDialog.value = true
                }
            }
        }
    }

    fun selectJlcCloudProject(project: JlcCloudProject) {
        val cookie = readJlcCookie()
        _jlcCloudState.value = _jlcCloudState.value.copy(
            isLoadingProjectPcbs = true,
            downloadStatusText = "正在读取「${project.title}」的 PCB 列表…",
            errorMessage = null
        )
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    JlcCloudClient.fetchProjectPcbs(
                        cookie = cookie,
                        project = project,
                        onStatus = { status ->
                            _jlcCloudState.value = _jlcCloudState.value.copy(downloadStatusText = status)
                        }
                    )
                }
            }.onSuccess { bundle ->
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    selectedProjectBundle = bundle,
                    isLoadingProjectPcbs = false,
                    downloadStatusText = ""
                )
            }.onFailure { e ->
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    isLoadingProjectPcbs = false,
                    downloadStatusText = "",
                    errorMessage = e.message ?: "读取项目 PCB 列表失败"
                )
            }
        }
    }

    fun backToJlcProjectList() {
        _jlcCloudState.value = _jlcCloudState.value.copy(
            selectedProjectBundle = null,
            errorMessage = null
        )
    }

    fun downloadAndLoadJlcPcb(bundle: JlcProjectPcbBundle, pcbItem: JlcCloudPcbItem) {
        val cookie = readJlcCookie()
        _jlcCloudState.value = _jlcCloudState.value.copy(
            isDownloadingPcb = true,
            downloadStatusText = "正在下载 PCB「${pcbItem.title}」…",
            errorMessage = null
        )
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val board = JlcCloudClient.downloadAndParsePcb(
                        cookie = cookie,
                        bundle = bundle,
                        pcbItem = pcbItem,
                        onStatus = { status ->
                            _jlcCloudState.value = _jlcCloudState.value.copy(downloadStatusText = status)
                        }
                    )
                    val existing = _pcbBoards.value.firstOrNull { it.id == board.id }
                    val merged = if (existing != null) {
                        board.copy(solderedIds = existing.solderedIds)
                    } else board
                    pcbRepo.save(merged)
                    merged
                }
            }.onSuccess { board ->
                _pcbBoards.value = listOf(board) + _pcbBoards.value.filterNot { it.id == board.id }
                _activePcbId.value = board.id
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    isDownloadingPcb = false,
                    downloadStatusText = ""
                )
                _showJlcProjectBrowser.value = false
                showToast("已从嘉立创加载「${board.title}」(${board.components.size} 颗元件)")
            }.onFailure { e ->
                _jlcCloudState.value = _jlcCloudState.value.copy(
                    isDownloadingPcb = false,
                    downloadStatusText = "",
                    errorMessage = "加载 PCB 失败：${e.message ?: "请检查网络或重新登录"}"
                )
            }
        }
    }

    fun logoutJlcAccount() {
        jlcPrefs.edit().remove("cookie").remove("userName").apply()
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
        _jlcCloudState.value = JlcCloudUiState()
        _showJlcProjectBrowser.value = false
        showToast("已退出嘉立创账号")
    }

    // =========================================================================
    // LAN Peer-to-Peer Backup Sharing & Receiving
    // =========================================================================

    fun startLanShareSession() {
        stopLanShareSession()
        val hasJlc = readJlcCookie().isNotBlank()
        val jlcName = readJlcUserName()
        val initialSelection = BackupSelection(
            includeBoxes = true,
            includeTemplates = true,
            includePcbs = true,
            includeRecycleBin = true,
            includeJlcSession = hasJlc
        )
        val totalBoxes = _storageBoxes.value.size
        val totalMaterials = _storageBoxes.value.sumOf { it.totalMaterialsCount }
        val totalTemplates = _userTemplates.value.size
        val totalPcbs = _pcbBoards.value.size
        val totalRecycle = _recycleBin.value.totalCount

        _showLanShareSheet.value = true
        _lanShareState.value = LanShareState(
            isSharing = false,
            boxCount = totalBoxes,
            materialCount = totalMaterials,
            templateCount = totalTemplates,
            pcbCount = totalPcbs,
            recycleCount = totalRecycle,
            hasJlcSession = hasJlc,
            jlcUserName = jlcName,
            selection = initialSelection
        )
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val bundle = buildCurrentBackup(initialSelection)
                    val jsonBytes = BackupManager.serializeBundle(bundle).toByteArray(Charsets.UTF_8)
                    val server = LanSyncEngine.ShareServer(
                        initialBackupJsonBytes = jsonBytes,
                        deviceName = LanSyncEngine.deviceDisplayName(),
                        initialBoxCount = bundle.boxes.size,
                        initialMaterialCount = bundle.totalMaterialsCount,
                        initialTemplateCount = bundle.userTemplates.size,
                        initialPcbCount = bundle.pcbBoards.size,
                        initialRecycleCount = bundle.recycleBinCount,
                        initialHasJlcSession = bundle.hasJlcSession,
                        onDownloadCountChanged = { count ->
                            _lanShareState.value = _lanShareState.value.copy(downloadCount = count)
                        }
                    )
                    val (ip, port) = server.start()
                    lanShareServer = server
                    ip to port
                }
            }.onSuccess { (ip, port) ->
                _lanShareState.value = _lanShareState.value.copy(
                    isSharing = true,
                    ip = ip,
                    port = port,
                    shareUrl = "http://$ip:$port/backup.json",
                    errorMessage = null
                )
            }.onFailure { e ->
                _lanShareState.value = _lanShareState.value.copy(
                    isSharing = false,
                    errorMessage = "启动局域网共享失败：${e.message ?: "请检查 Wi-Fi 连接"}"
                )
            }
        }
    }

    fun updateLanShareSelection(newSelection: BackupSelection) {
        _lanShareState.value = _lanShareState.value.copy(selection = newSelection)
        val server = lanShareServer ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bundle = buildCurrentBackup(newSelection)
                val jsonBytes = BackupManager.serializeBundle(bundle).toByteArray(Charsets.UTF_8)
                server.updatePayload(
                    newBytes = jsonBytes,
                    newBoxCount = bundle.boxes.size,
                    newMaterialCount = bundle.totalMaterialsCount,
                    newTemplateCount = bundle.userTemplates.size,
                    newPcbCount = bundle.pcbBoards.size,
                    newRecycleCount = bundle.recycleBinCount,
                    newHasJlcSession = bundle.hasJlcSession
                )
            }
        }
    }

    fun stopLanShareSession() {
        runCatching { lanShareServer?.stop() }
        lanShareServer = null
        _showLanShareSheet.value = false
        _lanShareState.value = LanShareState()
    }

    fun startLanReceiveDiscovery() {
        runCatching { lanPeerDiscoverer?.stop() }
        lanPeerDiscoverer = null
        _showLanReceiveSheet.value = true
        _lanReceiveState.value = LanReceiveState(isScanning = true, peers = emptyList())

        val discoverer = LanSyncEngine.PeerDiscoverer { peer ->
            val current = _lanReceiveState.value.peers
            val updated = (current.filterNot { it.endpointKey == peer.endpointKey } + peer)
                .sortedByDescending { it.lastSeenAt }
            _lanReceiveState.value = _lanReceiveState.value.copy(peers = updated)
        }
        lanPeerDiscoverer = discoverer
        discoverer.start()
    }

    fun stopLanReceiveDiscovery() {
        runCatching { lanPeerDiscoverer?.stop() }
        lanPeerDiscoverer = null
        _showLanReceiveSheet.value = false
        _lanReceiveState.value = LanReceiveState()
    }

    fun importBackupFromLanAddress(rawAddress: String) {
        if (_lanReceiveState.value.isDownloading) return
        _lanReceiveState.value = _lanReceiveState.value.copy(
            isDownloading = true,
            errorMessage = null
        )
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val json = LanSyncEngine.fetchBackupJson(rawAddress)
                    BackupManager.parseBundle(json)
                }
            }.onSuccess { bundle ->
                stopLanReceiveDiscovery()
                _pendingImportBundle.value = bundle
                val recycleText = if (bundle.recycleBinCount > 0) " · 回收站 ${bundle.recycleBinCount} 项" else ""
                showToast("已从局域网拉取 ${bundle.boxes.size} 个盒子 · ${bundle.totalMaterialsCount} 种物料$recycleText")
            }.onFailure { e ->
                _lanReceiveState.value = _lanReceiveState.value.copy(
                    isDownloading = false,
                    errorMessage = "拉取失败：${e.message ?: "请确认对方处于共享页且在同一 Wi-Fi 下"}"
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { lanShareServer?.stop() }
        runCatching { lanPeerDiscoverer?.stop() }
        printerClient.stopScan()
        printerClient.disconnect()
    }
}
