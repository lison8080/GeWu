package com.niimprint.b2pro.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.niimprint.b2pro.cloud.JlcCloudClient
import com.niimprint.b2pro.cloud.JlcCloudPcbItem
import com.niimprint.b2pro.cloud.JlcCloudProject
import com.niimprint.b2pro.cloud.JlcProjectPcbBundle
import com.niimprint.b2pro.cloud.JlcUserProfile
import com.niimprint.b2pro.ui.theme.IosTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class JlcCloudUiState(
    val user: JlcUserProfile? = null,
    val isCheckingSession: Boolean = false,
    val isLoadingProjects: Boolean = false,
    val projects: List<JlcCloudProject> = emptyList(),
    val selectedProjectBundle: JlcProjectPcbBundle? = null,
    val isLoadingProjectPcbs: Boolean = false,
    val isDownloadingPcb: Boolean = false,
    val downloadStatusText: String = "",
    val errorMessage: String? = null
)

/**
 * Full-screen interactive WebView dialog for signing into JLC / EasyEDA Pro (`passport.jlc.com`).
 * Supports phone SMS, password, and WeChat/JLC login natively; captures session cookies automatically.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun JlcWebLoginDialog(
    onAuthCodeCaptured: (code: String, cookie: String) -> Unit,
    onCheckCookiesLogin: (cookie: String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    var usePcLogin by remember { mutableStateOf(false) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var handledCode by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(c.cardBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // iOS Modal Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭",
                    tint = c.primaryText,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(c.secondaryFill)
                        .clickable(onClick = onDismiss)
                        .padding(6.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "登录嘉立创 EDA",
                        color = c.primaryText,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        text = "登录成功后自动拉取云端项目",
                        color = c.tertiaryText,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
                Text(
                    text = if (usePcLogin) "手机页" else "桌面页",
                    color = c.blue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(c.blue.copy(alpha = 0.12f))
                        .clickable {
                            usePcLogin = !usePcLogin
                            val target = if (usePcLogin) JlcCloudClient.LOGIN_PC_URL else JlcCloudClient.LOGIN_MOBILE_URL
                            webViewRef?.loadUrl(target)
                        }
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                )
                Text(
                    text = "同步项目",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(c.green)
                        .clickable {
                            val cm = CookieManager.getInstance()
                            cm.flush()
                            val cookie = cm.getCookie(JlcCloudClient.BASE_URL).orEmpty()
                            onCheckCookiesLogin(cookie)
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            if (pageProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { pageProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = c.blue,
                    trackColor = c.secondaryFill
                )
            } else {
                HorizontalDivider(thickness = 0.5.dp, color = c.separator)
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        webViewRef = this
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)

                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            setSupportZoom(true)
                            builtInZoomControls = true
                            displayZoomControls = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            userAgentString =
                                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                pageProgress = newProgress
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val uri = request?.url ?: return false
                                val urlStr = uri.toString()
                                if (urlStr.startsWith("https://pro.lceda.cn") || urlStr.startsWith("http://pro.lceda.cn")) {
                                    val code = uri.getQueryParameter("code")
                                    if (!code.isNullOrBlank() && code != handledCode) {
                                        handledCode = code
                                        cm.flush()
                                        val cookie = cm.getCookie(JlcCloudClient.BASE_URL).orEmpty()
                                        onAuthCodeCaptured(code, cookie)
                                    }
                                }
                                // Keep http/https inside WebView
                                return !(urlStr.startsWith("http://") || urlStr.startsWith("https://"))
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                if (url != null && url.contains("pro.lceda.cn")) {
                                    val code = runCatching { Uri.parse(url).getQueryParameter("code") }.getOrNull()
                                    if (!code.isNullOrBlank() && code != handledCode) {
                                        handledCode = code
                                        cm.flush()
                                        onAuthCodeCaptured(code, cm.getCookie(JlcCloudClient.BASE_URL).orEmpty())
                                    }
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                cm.flush()
                                if (url != null && url.contains("pro.lceda.cn")) {
                                    val cookie = cm.getCookie(JlcCloudClient.BASE_URL).orEmpty()
                                    if (cookie.isNotBlank()) {
                                        onCheckCookiesLogin(cookie)
                                    }
                                }
                            }
                        }

                        loadUrl(JlcCloudClient.LOGIN_MOBILE_URL)
                    }
                }
            )
        }
    }
}

/**
 * Bottom sheet showing the user's JLC EasyEDA Pro cloud projects & allowing them to pick
 * a project and then select a specific PCB document to download and load into the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JlcCloudProjectBrowserSheet(
    state: JlcCloudUiState,
    onRefreshProjects: () -> Unit,
    onSelectProject: (JlcCloudProject) -> Unit,
    onBackToProjects: () -> Unit,
    onSelectPcb: (JlcProjectPcbBundle, JlcCloudPcbItem) -> Unit,
    onLogout: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = IosTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    var selectedWorkspace by remember { mutableStateOf("全部") }

    val workspaces = remember(state.projects) {
        val names = state.projects.map { it.workspaceName }.distinct()
        if (names.size > 1) listOf("全部") + names else emptyList()
    }

    val filteredProjects = remember(state.projects, searchQuery, selectedWorkspace) {
        val q = searchQuery.trim()
        state.projects.filter { p ->
            val passWs = selectedWorkspace == "全部" || p.workspaceName == selectedWorkspace
            val passQ = q.isEmpty() ||
                p.title.contains(q, ignoreCase = true) ||
                p.description.contains(q, ignoreCase = true) ||
                p.workspaceName.contains(q, ignoreCase = true)
            passWs && passQ
        }
    }

    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA) }

    ModalBottomSheet(
        onDismissRequest = { if (!state.isDownloadingPcb) onDismiss() },
        sheetState = sheetState,
        containerColor = c.groupedBackground,
        dragHandle = { IosSheetHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Top Account & Action Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(c.blue.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Person, contentDescription = null, tint = c.blue, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.user?.displayName ?: "嘉立创云端工程",
                        color = c.primaryText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "嘉立创 EDA 专业版 · 共 ${state.projects.size} 个项目",
                        color = c.secondaryText,
                        fontSize = 11.5.sp
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "刷新项目列表",
                    tint = c.blue,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.blue.copy(alpha = 0.12f))
                        .clickable(enabled = !state.isLoadingProjects && !state.isDownloadingPcb) { onRefreshProjects() }
                        .padding(7.dp)
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = "退出登录",
                    tint = c.red,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.red.copy(alpha = 0.10f))
                        .clickable(enabled = !state.isDownloadingPcb) { onLogout() }
                        .padding(7.dp)
                )
            }

            // Error notice banner
            if (!state.errorMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.red.copy(alpha = 0.12f))
                        .padding(10.dp)
                ) {
                    Text(state.errorMessage, color = c.red, fontSize = 12.5.sp)
                }
            }

            // Downloading Progress Overlay Banner
            if (state.isDownloadingPcb) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.blue.copy(alpha = 0.12f))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(color = c.blue, modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text(
                        text = state.downloadStatusText.ifBlank { "正在下载并解析云端 PCB…" },
                        color = c.blue,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            val bundle = state.selectedProjectBundle
            if (bundle != null) {
                // Step 2: Select PCB inside chosen Project
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.cardBackground)
                        .clickable(enabled = !state.isDownloadingPcb) { onBackToProjects() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = c.blue, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(bundle.project.title, color = c.primaryText, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "共 ${bundle.pcbs.size} 个 PCB · ${bundle.footprintUuids.size} 个封装 · ${bundle.deviceUuids.size} 种器件",
                            color = c.secondaryText,
                            fontSize = 11.5.sp
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (bundle.pcbs.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(c.cardBackground)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("该工程下暂无 PCB 文档，请返回选择其他项目", color = c.tertiaryText, fontSize = 13.5.sp)
                                if (bundle.diagnosticNote.isNotBlank()) {
                                    Text(
                                        text = bundle.diagnosticNote,
                                        color = c.orange,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    } else {
                        IosGroupedSection(title = "选择要加载的 PCB (${bundle.pcbs.size})") {
                            bundle.pcbs.forEachIndexed { idx, pcb ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !state.isDownloadingPcb) { onSelectPcb(bundle, pcb) }
                                        .padding(horizontal = 14.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(c.green.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Rounded.DeveloperBoard, contentDescription = null, tint = c.green, modifier = Modifier.size(22.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(pcb.title, color = c.primaryText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val pre = pcb.preloadedBoard
                                        val subText = if (pre != null) {
                                            String.format(
                                                Locale.US,
                                                "%.1f×%.1fmm · %d 颗元件",
                                                pre.widthMm,
                                                pre.heightMm,
                                                pre.components.size
                                            )
                                        } else if (pcb.updateTime > 0L) {
                                            "更新于 ${dateFmt.format(Date(pcb.updateTime))}"
                                        } else {
                                            "点击加载到 PCB 视图"
                                        }
                                        Text(subText, color = c.tertiaryText, fontSize = 11.5.sp)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(c.blue.copy(alpha = 0.13f))
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = c.blue, modifier = Modifier.size(15.dp))
                                        Text("加载", color = c.blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                if (idx < bundle.pcbs.lastIndex) IosHairlineDivider(startIndent = 66.dp)
                            }
                        }
                    }
                }
            } else {
                // Step 1: Browse All Cloud Projects
                IosSearchBar(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "搜索嘉立创项目名称"
                )

                if (workspaces.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        workspaces.forEach { ws ->
                            IosActionChip(
                                label = ws,
                                icon = Icons.Rounded.Folder,
                                selected = selectedWorkspace == ws,
                                onClick = { selectedWorkspace = ws }
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    when {
                        state.isLoadingProjects || state.isLoadingProjectPcbs -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = c.blue, strokeWidth = 3.dp)
                                Text(
                                    text = if (state.isLoadingProjectPcbs) {
                                        state.downloadStatusText.ifBlank { "正在读取项目中的 PCB 列表…" }
                                    } else {
                                        "正在拉取嘉立创云端项目…"
                                    },
                                    color = c.secondaryText,
                                    fontSize = 13.5.sp
                                )
                            }
                        }
                        filteredProjects.isEmpty() -> {
                            Box(modifier = Modifier.align(Alignment.Center)) {
                                Text(
                                    text = if (state.projects.isEmpty()) "未拉取到专业版云端项目，点右上角刷新重试" else "没有匹配的项目",
                                    color = c.tertiaryText,
                                    fontSize = 13.5.sp
                                )
                            }
                        }
                        else -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                            ) {
                                IosGroupedSection(title = "选择项目 (${filteredProjects.size})") {
                                    filteredProjects.forEachIndexed { idx, proj ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onSelectProject(proj) }
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(c.blue.copy(alpha = 0.12f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Rounded.Folder, contentDescription = null, tint = c.blue, modifier = Modifier.size(21.dp))
                                            }
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = proj.title,
                                                    color = c.primaryText,
                                                    fontSize = 14.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = proj.workspaceName,
                                                        color = c.blue,
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .background(c.blue.copy(alpha = 0.10f))
                                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                    if (proj.updateTime > 0L) {
                                                        Text(
                                                            text = dateFmt.format(Date(proj.updateTime)),
                                                            color = c.tertiaryText,
                                                            fontSize = 11.sp
                                                        )
                                                    }
                                                }
                                            }
                                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = c.tertiaryText, modifier = Modifier.size(18.dp))
                                        }
                                        if (idx < filteredProjects.lastIndex) IosHairlineDivider(startIndent = 63.dp)
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
