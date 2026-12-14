package com.niimprint.b2pro.cloud

import com.niimprint.b2pro.model.EasyEdaPcbParser
import com.niimprint.b2pro.model.PcbBoard
import com.niimprint.b2pro.model.SimpleJson
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class JlcUserProfile(
    val uuid: String,
    val nickname: String,
    val username: String = "",
    val avatarUrl: String = ""
) {
    val displayName: String
        get() = nickname.ifBlank { username.ifBlank { "嘉立创用户" } }
}

data class JlcCloudProject(
    val uuid: String,
    val title: String,
    val description: String = "",
    val workspaceName: String = "个人空间",
    val orgUuid: String? = null,
    val updateTime: Long = 0L
)

data class JlcCloudPcbItem(
    val uuid: String,
    val title: String,
    val projectUuid: String,
    val updateTime: Long = 0L,
    val dataStr: String? = null,
    val dataStrId: String? = null,
    val keyHex: String? = null,
    val ivHex: String? = null,
    val preloadedBoard: PcbBoard? = null // populated directly for v4 .epru branch projects!
)

data class JlcProjectPcbBundle(
    val project: JlcCloudProject,
    val pcbs: List<JlcCloudPcbItem>,
    val footprintUuids: List<String> = emptyList(),
    val deviceUuids: List<String> = emptyList(),
    val branchUuid: String? = null,
    val protocolVersion: String = "v4",
    val diagnosticNote: String = ""
)

/**
 * Authenticated cloud client for EasyEDA Pro (嘉立创 EDA 专业版, `pro.lceda.cn`).
 * Supports BOTH:
 *  - Modern v4 branch/snapshot/history projects (`/api/v4/projects/{uuid}` -> branch -> histories -> encrypted `.epru`)
 *  - Legacy v2/v3 projects (`/api/projects/{uuid}/ticket` -> `/api/v2/documents/lists` + footprints + devices)
 */
object JlcCloudClient {

    const val BASE_URL = "https://pro.lceda.cn"
    const val LOGIN_MOBILE_URL =
        "https://passport.jlc.com/m/login?appId=JLC_EDA_PRO&redirectUrl=https%3A%2F%2Fpro.lceda.cn%2Feditor"
    const val LOGIN_PC_URL =
        "https://passport.jlc.com/login?appId=JLC_EDA_PRO&redirectUrl=https%3A%2F%2Fpro.lceda.cn%2Feditor"
    const val EDITOR_URL = "https://pro.lceda.cn/editor"

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private const val DOC_TYPE_PCB = 3

    fun exchangeLoginCode(code: String, currentCookie: String): List<String> {
        val encCode = URLEncoder.encode(code, "UTF-8")
        val ts = System.currentTimeMillis()
        val url = "$BASE_URL/login?code=$encCode&state=$ts&from=editor&type=auto_login"
        val conn = openConnection(url, "GET", currentCookie)
        return try {
            conn.responseCode
            val cookies = ArrayList<String>()
            conn.headerFields?.forEach { (k, vals) ->
                if (k != null && k.equals("Set-Cookie", ignoreCase = true) && vals != null) {
                    cookies.addAll(vals)
                }
            }
            cookies
        } finally {
            conn.disconnect()
        }
    }

    fun fetchCurrentUser(cookie: String): JlcUserProfile? {
        if (cookie.isBlank()) return null
        val resp = requestJson("$BASE_URL/api/user", "GET", cookie) ?: return null
        if (SimpleJson.asBoolean(resp["success"]) == false) return null
        val res = SimpleJson.asObject(resp["result"]) ?: return null
        val uuid = SimpleJson.asString(res["uuid"]).orEmpty()
        val nick = SimpleJson.asString(res["nickname"]).orEmpty()
        val uname = SimpleJson.asString(res["username"]).orEmpty()
        if (uuid.isEmpty() && nick.isEmpty() && uname.isEmpty()) return null
        return JlcUserProfile(
            uuid = uuid,
            nickname = nick,
            username = uname,
            avatarUrl = SimpleJson.asString(res["avatar"]).orEmpty()
        )
    }

    fun fetchAllProjects(cookie: String): List<JlcCloudProject> {
        val byUuid = LinkedHashMap<String, JlcCloudProject>()

        // 1. Personal workspace projects
        fetchProjectsForWorkspace(cookie, orgUuid = null, workspaceName = "个人空间")
            .forEach { byUuid[it.uuid] = it }

        // 2. Team / Organization workspaces
        runCatching {
            val teamResp = requestJson("$BASE_URL/api/teams?leftTree=true&pageSize=100", "GET", cookie)
            val teamRes = teamResp?.get("result")
            val teamList = SimpleJson.asList(teamRes)
                ?: SimpleJson.asList(SimpleJson.asObject(teamRes)?.get("lists"))
                ?: emptyList()
            for (raw in teamList) {
                val obj = SimpleJson.asObject(raw) ?: continue
                val teamUuid = SimpleJson.asString(obj["uuid"]) ?: continue
                val teamName = SimpleJson.asString(obj["name"])
                    ?: SimpleJson.asString(obj["title"])
                    ?: "团队空间"
                if (teamUuid.isBlank()) continue
                fetchProjectsForWorkspace(cookie, orgUuid = teamUuid, workspaceName = teamName)
                    .forEach { proj -> byUuid.putIfAbsent(proj.uuid, proj) }
            }
        }

        return byUuid.values.sortedByDescending { it.updateTime }
    }

    private fun fetchProjectsForWorkspace(
        cookie: String,
        orgUuid: String?,
        workspaceName: String
    ): List<JlcCloudProject> {
        val collected = ArrayList<JlcCloudProject>()
        val pageSize = 100
        for (page in 1..10) {
            val sb = StringBuilder("$BASE_URL/api/projects?page=$page&pageSize=$pageSize&leftTree=true")
            if (!orgUuid.isNullOrBlank()) {
                sb.append("&org_uuid=").append(URLEncoder.encode(orgUuid, "UTF-8"))
            }
            val resp = requestJson(sb.toString(), "GET", cookie) ?: break
            if (SimpleJson.asBoolean(resp["success"]) == false) {
                val msg = SimpleJson.asString(resp["message"]) ?: "未登录或无权访问"
                if (page == 1 && orgUuid == null) throw IllegalStateException(msg)
                break
            }
            val resultNode = resp["result"]
            val listNode = SimpleJson.asList(resultNode)
                ?: SimpleJson.asList(SimpleJson.asObject(resultNode)?.get("lists"))
                ?: SimpleJson.asList(SimpleJson.asObject(resultNode)?.get("list"))
                ?: SimpleJson.asList(SimpleJson.asObject(resultNode)?.get("data"))
                ?: emptyList()

            if (listNode.isEmpty()) break

            for (raw in listNode) {
                val obj = SimpleJson.asObject(raw) ?: continue
                val uuid = SimpleJson.asString(obj["uuid"]).orEmpty()
                if (uuid.isEmpty()) continue
                val title = SimpleJson.asString(obj["display_title"])
                    ?.takeIf { it.isNotBlank() }
                    ?: SimpleJson.asString(obj["name"])?.takeIf { it.isNotBlank() }
                    ?: SimpleJson.asString(obj["title"])?.takeIf { it.isNotBlank() }
                    ?: "未命名工程"
                val desc = SimpleJson.asString(obj["description"]).orEmpty()
                val updated = parseTimestamp(obj["updateTime"] ?: obj["updated_at"] ?: obj["update_time"])
                collected.add(
                    JlcCloudProject(
                        uuid = uuid,
                        title = title,
                        description = desc,
                        workspaceName = workspaceName,
                        orgUuid = orgUuid,
                        updateTime = updated
                    )
                )
            }

            if (listNode.size < pageSize) break
        }
        return collected
    }

    /**
     * Lists ALL PCB documents inside the selected project WITHOUT downloading project snapshots!
     * 1. First queries lightweight `/api/v4/projects/{uuid}/branches/{branch}/structures` (~2 KB JSON)
     * 2. Falls back to lightweight legacy `/api/projects/{uuid}/ticket` + `/api/v2/documents/lists`
     * Actual PCB geometry is downloaded ONLY after the user picks a specific PCB!
     */
    fun fetchProjectPcbs(
        cookie: String,
        project: JlcCloudProject,
        onStatus: (String) -> Unit = {}
    ): JlcProjectPcbBundle {
        val notes = ArrayList<String>()

        // 1. Lightweight v4 structures tree (~2 KB, instant PCB listing without downloading any chunks!)
        val v4Struct = runCatching {
            fetchProjectStructureV4(cookie, project, onStatus)
        }.onFailure { e ->
            notes.add("v4-tree: ${e.message}")
        }.getOrNull()

        if (v4Struct != null && v4Struct.pcbs.isNotEmpty()) {
            return v4Struct
        }

        // 2. Lightweight legacy v2/v3 project ticket + PCB metadata list
        val v2Result = runCatching {
            fetchProjectPcbsV2(cookie, project, onStatus)
        }.onFailure { e ->
            notes.add("v2: ${e.message}")
        }.getOrNull()

        if (v2Result != null && v2Result.pcbs.isNotEmpty()) {
            return v2Result
        }

        // 3. Last-resort fallback: if structures tree was missing on a v4 branch, stream-scan branch once
        val branchUuid = v4Struct?.branchUuid
        if (!branchUuid.isNullOrBlank()) {
            val scanned = runCatching {
                streamDownloadV4Boards(cookie, project, branchUuid, targetPcbUuid = null, onStatus = onStatus)
            }.onFailure { e ->
                notes.add("v4-scan: ${e.message}")
            }.getOrNull()
            if (!scanned.isNullOrEmpty()) {
                return JlcProjectPcbBundle(
                    project = project,
                    pcbs = scanned.mapIndexed { idx, b ->
                        val pcbTitle = b.title.ifBlank { "PCB_${idx + 1}" }
                        JlcCloudPcbItem(
                            uuid = b.id,
                            title = pcbTitle,
                            projectUuid = project.uuid,
                            updateTime = project.updateTime,
                            preloadedBoard = b.copy(title = formatProjectPcbTitle(project.title, pcbTitle))
                        )
                    },
                    branchUuid = branchUuid,
                    protocolVersion = "v4"
                )
            }
        }

        val diag = notes.filter { it.isNotBlank() }.joinToString("；")
        return JlcProjectPcbBundle(
            project = project,
            pcbs = emptyList(),
            branchUuid = branchUuid,
            protocolVersion = "v4",
            diagnosticNote = diag
        )
    }

    /**
     * Fetches ONLY the tiny project directory tree (`/structures`, ~2 KB) to list all PCBs instantly.
     */
    private fun fetchProjectStructureV4(
        cookie: String,
        project: JlcCloudProject,
        onStatus: (String) -> Unit
    ): JlcProjectPcbBundle? {
        val extraHeaders = mapOf("path" to project.uuid)
        onStatus("正在读取工程目录结构…")
        val projResp = requestJson("$BASE_URL/api/v4/projects/${project.uuid}", "GET", cookie, extraHeaders = extraHeaders)
            ?: return null
        if (SimpleJson.asBoolean(projResp["success"]) == false) return null
        val projResult = SimpleJson.asObject(projResp["result"]) ?: return null

        var branchUuid = SimpleJson.asString(projResult["branch_uuid"])
            ?: SimpleJson.asString(projResult["branchUuid"])
            ?: SimpleJson.asString(projResult["default_branch"])

        if (branchUuid.isNullOrBlank()) {
            val brListResp = requestJson(
                "$BASE_URL/api/v4/projects/${project.uuid}/branches",
                "GET",
                cookie,
                extraHeaders = extraHeaders
            )
            val brList = SimpleJson.asList(brListResp?.get("result"))
                ?: SimpleJson.asList(SimpleJson.asObject(brListResp?.get("result"))?.get("lists"))
                ?: emptyList()
            branchUuid = brList.firstNotNullOfOrNull { raw ->
                val o = SimpleJson.asObject(raw)
                SimpleJson.asString(o?.get("uuid")) ?: SimpleJson.asString(o?.get("branch_uuid"))
            }
        }
        if (branchUuid.isNullOrBlank()) return null

        val structResp = requestJson(
            "$BASE_URL/api/v4/projects/${project.uuid}/branches/$branchUuid/structures",
            "GET",
            cookie,
            extraHeaders = extraHeaders
        )
        val structResult = SimpleJson.asObject(structResp?.get("result"))
        val rawStruct = structResult?.get("structure")
        val structObj = when (rawStruct) {
            is String -> SimpleJson.asObject(runCatching { SimpleJson.parse(rawStruct) }.getOrNull())
            is Map<*, *> -> SimpleJson.asObject(rawStruct)
            else -> null
        }

        val pcbsObj = SimpleJson.asObject(structObj?.get("pcbs")).orEmpty()
        val boardsObj = SimpleJson.asObject(structObj?.get("boards")).orEmpty()
        val pcbItems = ArrayList<JlcCloudPcbItem>()

        for ((pcbUuid, rawPcb) in pcbsObj) {
            val o = SimpleJson.asObject(rawPcb) ?: continue
            if (SimpleJson.asBoolean(o["isDelete"]) == true) continue
            val uuid = SimpleJson.asString(o["uuid"])?.takeIf { it.isNotBlank() } ?: pcbUuid
            val title = SimpleJson.asString(o["title"])?.takeIf { it.isNotBlank() }
                ?: SimpleJson.asString(o["name"])?.takeIf { it.isNotBlank() }
                ?: "PCB_${uuid.take(6)}"
            val updated = parseTimestamp(o["updateTime"] ?: o["updated_at"])
            pcbItems.add(
                JlcCloudPcbItem(
                    uuid = uuid,
                    title = title,
                    projectUuid = project.uuid,
                    updateTime = if (updated > 0L) updated else project.updateTime
                )
            )
        }

        // Also check boards map in case a board references a pcbUuid not listed directly
        if (pcbItems.isEmpty() && boardsObj.isNotEmpty()) {
            for ((_, rawBoard) in boardsObj) {
                val b = SimpleJson.asObject(rawBoard) ?: continue
                val pcbUuid = SimpleJson.asString(b["pcb"]) ?: SimpleJson.asString(b["pcbUuid"]) ?: continue
                if (pcbUuid.isBlank()) continue
                val title = SimpleJson.asString(b["name"]) ?: SimpleJson.asString(b["title"]) ?: "PCB"
                pcbItems.add(
                    JlcCloudPcbItem(
                        uuid = pcbUuid,
                        title = title,
                        projectUuid = project.uuid,
                        updateTime = project.updateTime
                    )
                )
            }
        }

        return JlcProjectPcbBundle(
            project = project,
            pcbs = pcbItems.sortedByDescending { it.updateTime },
            branchUuid = branchUuid,
            protocolVersion = "v4"
        )
    }

    /**
     * Stream-downloads a v4 branch snapshot/history chain, parsing ONLY `targetPcbUuid`
     * (when provided) plus referenced footprints & devices, discarding all BLOBs/3D/schematics/other PCBs on the fly!
     */
    private fun streamDownloadV4Boards(
        cookie: String,
        project: JlcCloudProject,
        branchUuid: String,
        targetPcbUuid: String?,
        onStatus: (String) -> Unit
    ): List<PcbBoard> {
        val extraHeaders = mapOf("path" to project.uuid)
        val branchResp = requestJson(
            "$BASE_URL/api/v4/projects/${project.uuid}/branches/$branchUuid",
            "GET",
            cookie,
            extraHeaders = extraHeaders
        ) ?: return emptyList()
        if (SimpleJson.asBoolean(branchResp["success"]) == false) return emptyList()
        val branchResult = SimpleJson.asObject(branchResp["result"]) ?: return emptyList()
        val historyUuid = SimpleJson.asString(branchResult["history_uuid"])
            ?: SimpleJson.asString(branchResult["historyUuid"])
            ?: return emptyList()

        onStatus("正在获取该 PCB 所在快照索引…")
        var historyResp = requestJson(
            "$BASE_URL/api/v4/projects/${project.uuid}/branches/$branchUuid/histories/$historyUuid",
            "GET",
            cookie,
            extraHeaders = extraHeaders
        )
        var historyList = extractHistoryList(historyResp)
        if (historyList.isEmpty()) {
            val snapUrl = "$BASE_URL/api/v4/projects/branches/histories" +
                "?path=${URLEncoder.encode(project.uuid, "UTF-8")}" +
                "&project=${URLEncoder.encode(project.uuid, "UTF-8")}" +
                "&branch=${URLEncoder.encode(branchUuid, "UTF-8")}" +
                "&history=${URLEncoder.encode(historyUuid, "UTF-8")}" +
                "&limit=50"
            historyResp = requestJson(snapUrl, "GET", cookie, extraHeaders = extraHeaders)
            historyList = extractHistoryList(historyResp)
        }
        if (historyList.isEmpty()) return emptyList()

        val chain = ArrayList<Map<String, Any?>>()
        for (entry in historyList) {
            chain.add(entry)
            val snap = SimpleJson.asString(entry["snapshot"])
            val snapUrl = SimpleJson.asString(entry["snapshotUrl"])
            if (!snap.isNullOrBlank() && !snapUrl.isNullOrBlank()) break
        }
        chain.reverse()

        val streamParser = EasyEdaPcbParser.EpruStreamingParser(targetPcbUuid = targetPcbUuid)
        var parsedChunks = 0
        for ((idx, entry) in chain.withIndex()) {
            onStatus("正在流式提取目标 PCB (${idx + 1}/${chain.size})…")
            val snap = SimpleJson.asString(entry["snapshot"]).orEmpty()
            val snapUrl = SimpleJson.asString(entry["snapshotUrl"]).orEmpty()
            val dataUrl = SimpleJson.asString(entry["dataStrUrl"]).orEmpty()
            val isSnap = snap.isNotBlank() && snapUrl.isNotBlank()

            val baseChunkUrl = resolveAbsoluteUrl(if (isSnap) snapUrl else dataUrl)
            if (baseChunkUrl.isBlank()) continue
            val maxNum = if (isSnap) {
                SimpleJson.asInt(entry["snapshot_num"]) ?: 0
            } else {
                SimpleJson.asInt(entry["num"]) ?: 0
            }
            val keyHex = SimpleJson.asString(entry["key"]).orEmpty()
            val ivHex = if (isSnap) {
                snap
            } else {
                SimpleJson.asString(entry["iv"])?.takeIf { it.isNotBlank() }
                    ?: SimpleJson.asString(entry["uuid"]).orEmpty()
            }

            for (u in 0..maxNum.coerceIn(0, 64)) {
                val chunkUrl = if (u == 0) baseChunkUrl else "$baseChunkUrl-$u"
                val chunkBytes = downloadBinary(chunkUrl) ?: continue
                runCatching {
                    decryptAndStreamInto(chunkBytes, keyHex, ivHex, streamParser)
                    parsedChunks++
                }
            }
        }

        if (parsedChunks == 0) return emptyList()
        onStatus("正在生成 PCB 几何与 BOM…")
        return streamParser.buildBoards(project.title)
    }

    /**
     * Legacy EasyEDA Pro v2/v3 cloud project loader:
     * /api/projects/{uuid}/ticket?g_ticket=-1 + /api/v2/documents/lists (docType = 3)
     */
    private fun fetchProjectPcbsV2(
        cookie: String,
        project: JlcCloudProject,
        onStatus: (String) -> Unit
    ): JlcProjectPcbBundle? {
        val extraHeaders = mapOf("path" to project.uuid)
        onStatus("正在尝试兼容模式读取工程…")
        val ticketUrl = "$BASE_URL/api/projects/${project.uuid}/ticket?g_ticket=-1"
        val ticketResp = requestJson(ticketUrl, "GET", cookie, extraHeaders = extraHeaders) ?: return null
        if (SimpleJson.asBoolean(ticketResp["success"]) == false) return null
        val snapshot = SimpleJson.asObject(ticketResp["result"]) ?: return null

        val pcbUuids = extractKeys(snapshot["pcbs"])
        val fpUuids = extractKeys(snapshot["footprints"])
        val devUuids = extractKeys(snapshot["devices"])

        if (pcbUuids.isEmpty()) {
            return JlcProjectPcbBundle(
                project = project,
                pcbs = emptyList(),
                footprintUuids = fpUuids,
                deviceUuids = devUuids,
                protocolVersion = "v2"
            )
        }

        val pcbs = ArrayList<JlcCloudPcbItem>()
        for (chunk in pcbUuids.chunked(30)) {
            val body = SimpleJson.stringify(mapOf("uuids" to chunk, "docType" to DOC_TYPE_PCB))
            val docResp = requestJson(
                "$BASE_URL/api/v2/documents/lists",
                "POST",
                cookie,
                jsonBody = body,
                extraHeaders = extraHeaders
            ) ?: continue
            val docs = SimpleJson.asList(docResp["result"]).orEmpty()
            for (raw in docs) {
                val o = SimpleJson.asObject(raw) ?: continue
                val uuid = SimpleJson.asString(o["uuid"]).orEmpty()
                if (uuid.isEmpty()) continue
                val title = SimpleJson.asString(o["display_title"])
                    ?.takeIf { it.isNotBlank() }
                    ?: SimpleJson.asString(o["title"])?.takeIf { it.isNotBlank() }
                    ?: SimpleJson.asString(o["name"])?.takeIf { it.isNotBlank() }
                    ?: "PCB_${uuid.take(6)}"
                pcbs.add(
                    JlcCloudPcbItem(
                        uuid = uuid,
                        title = title,
                        projectUuid = project.uuid,
                        updateTime = parseTimestamp(o["updateTime"] ?: o["updated_at"]),
                        dataStr = SimpleJson.asString(o["dataStr"]),
                        dataStrId = SimpleJson.asString(o["dataStrId"]),
                        keyHex = SimpleJson.asString(o["key"]),
                        ivHex = SimpleJson.asString(o["iv"])
                    )
                )
            }
        }

        return JlcProjectPcbBundle(
            project = project,
            pcbs = pcbs.sortedByDescending { it.updateTime },
            footprintUuids = fpUuids,
            deviceUuids = devUuids,
            protocolVersion = "v2"
        )
    }

    /**
     * Downloads ONLY the selected PCB:
     * 1. If already preloaded, returns immediately.
     * 2. Tries single-document PCB fetch (`/api/v2/documents/lists` for just this 1 PCB UUID)
     *    and downloads ONLY the footprints & devices referenced by this PCB.
     * 3. For pure v4 branch-packed projects, streams branch chunks filtering ONLY for `pcbItem.uuid`
     *    (discarding all other PCBs, schematics, BLOBs, 3D models, and copper pours on the fly).
     */
    fun downloadAndParsePcb(
        cookie: String,
        bundle: JlcProjectPcbBundle,
        pcbItem: JlcCloudPcbItem,
        onStatus: (String) -> Unit = {}
    ): PcbBoard {
        if (pcbItem.preloadedBoard != null) {
            return pcbItem.preloadedBoard.copy(
                title = formatProjectPcbTitle(bundle.project.title, pcbItem.title)
            )
        }

        val extraHeaders = mapOf("path" to bundle.project.uuid)

        // 1. Try direct single-PCB document fetch first (works on v2/v3 & dual-indexed projects — zero unrelated data!)
        val directPcbItem = if (!pcbItem.dataStr.isNullOrBlank() || !pcbItem.dataStrId.isNullOrBlank()) {
            pcbItem
        } else {
            runCatching {
                onStatus("正在尝试单 PCB 直拉「${pcbItem.title}」…")
                val body = SimpleJson.stringify(mapOf("uuids" to listOf(pcbItem.uuid), "docType" to DOC_TYPE_PCB))
                val resp = requestJson("$BASE_URL/api/v2/documents/lists", "POST", cookie, jsonBody = body, extraHeaders = extraHeaders)
                val first = SimpleJson.asList(resp?.get("result"))?.firstOrNull()?.let { SimpleJson.asObject(it) }
                if (first != null && (!SimpleJson.asString(first["dataStr"]).isNullOrBlank() || !SimpleJson.asString(first["dataStrId"]).isNullOrBlank())) {
                    pcbItem.copy(
                        dataStr = SimpleJson.asString(first["dataStr"]),
                        dataStrId = SimpleJson.asString(first["dataStrId"]),
                        keyHex = SimpleJson.asString(first["key"]),
                        ivHex = SimpleJson.asString(first["iv"])
                    )
                } else null
            }.getOrNull()
        }

        if (directPcbItem != null) {
            onStatus("正在下载单个 PCB「${pcbItem.title}」…")
            val pcbText = resolveDataStr(
                dataStr = directPcbItem.dataStr,
                dataStrId = directPcbItem.dataStrId,
                keyHex = directPcbItem.keyHex,
                ivHex = directPcbItem.ivHex
            )
            if (!pcbText.isNullOrBlank()) {
                // First parse PCB skeleton to discover ONLY the footprint & device UUIDs actually used by THIS PCB!
                val skeleton = EasyEdaPcbParser.parseCloudPcb(pcbItem.title, pcbText, emptyMap(), emptyList())
                val neededFpUuids = skeleton.components.map { it.footprintUuid }.filter { it.isNotBlank() }.distinct()
                    .ifEmpty { bundle.footprintUuids }
                val neededDevUuids = skeleton.components.map { it.deviceUuid }.filter { it.isNotBlank() }.distinct()
                    .ifEmpty { bundle.deviceUuids }

                val fpDataMap = fetchFootprintsByIds(cookie, bundle.project.uuid, neededFpUuids, onStatus)
                val deviceList = fetchDevicesByIds(cookie, bundle.project.uuid, neededDevUuids, onStatus)

                onStatus("正在解析 PCB 几何与 BOM…")
                val combinedTitle = formatProjectPcbTitle(bundle.project.title, pcbItem.title)
                return EasyEdaPcbParser.parseCloudPcb(
                    title = combinedTitle,
                    pcbDataStr = pcbText,
                    footprintDataMap = fpDataMap,
                    deviceMetaList = deviceList
                ).copy(id = pcbItem.uuid)
            }
        }

        // 2. Pure v4 branch-snapshot storage: stream-filter ONLY the chosen PCB UUID!
        val branchUuid = bundle.branchUuid
        if (!branchUuid.isNullOrBlank()) {
            val boards = streamDownloadV4Boards(
                cookie = cookie,
                project = bundle.project,
                branchUuid = branchUuid,
                targetPcbUuid = pcbItem.uuid,
                onStatus = onStatus
            )
            val matched = boards.firstOrNull { it.id == pcbItem.uuid } ?: boards.firstOrNull()
            if (matched != null) {
                val combinedTitle = formatProjectPcbTitle(bundle.project.title, pcbItem.title.ifBlank { matched.title })
                return matched.copy(title = combinedTitle)
            }
        }

        throw IllegalStateException("未能从云端读取该 PCB 数据")
    }

    internal fun formatProjectPcbTitle(projectTitle: String, pcbTitle: String): String {
        val p = projectTitle.trim()
        val b = pcbTitle.trim()
        return when {
            p.isEmpty() -> b.ifEmpty { "未命名 PCB" }
            b.isEmpty() || b.equals(p, ignoreCase = true) -> p
            b.startsWith("$p ·") || b.startsWith("$p·") -> b
            else -> "$p · $b"
        }
    }

    private fun fetchFootprintsByIds(
        cookie: String,
        projectUuid: String,
        uuids: List<String>,
        onStatus: (String) -> Unit
    ): Map<String, Pair<String, String>> {
        if (uuids.isEmpty()) return emptyMap()
        val extraHeaders = mapOf("path" to projectUuid)
        val fpDataMap = LinkedHashMap<String, Pair<String, String>>()
        onStatus("仅拉取本板用到的 ${uuids.size} 个封装…")
        for (chunk in uuids.chunked(30)) {
            val body = SimpleJson.stringify(mapOf("uuids" to chunk))
            val resp = requestJson("$BASE_URL/api/v5/components/searchByIds", "POST", cookie, jsonBody = body, extraHeaders = extraHeaders)
                ?: continue
            for (raw in SimpleJson.asList(resp["result"]).orEmpty()) {
                val o = SimpleJson.asObject(raw) ?: continue
                val uuid = SimpleJson.asString(o["uuid"]).orEmpty()
                if (uuid.isEmpty()) continue
                val fpTitle = SimpleJson.asString(o["title"]) ?: SimpleJson.asString(o["display_title"]).orEmpty()
                val fpStr = runCatching {
                    resolveDataStr(
                        dataStr = SimpleJson.asString(o["dataStr"]),
                        dataStrId = SimpleJson.asString(o["dataStrId"]),
                        keyHex = SimpleJson.asString(o["key"]),
                        ivHex = SimpleJson.asString(o["iv"])
                    )
                }.getOrNull().orEmpty()
                fpDataMap[uuid] = fpTitle to fpStr
            }
        }
        return fpDataMap
    }

    private fun fetchDevicesByIds(
        cookie: String,
        projectUuid: String,
        uuids: List<String>,
        onStatus: (String) -> Unit
    ): List<Map<String, Any?>> {
        if (uuids.isEmpty()) return emptyList()
        val extraHeaders = mapOf("path" to projectUuid)
        val deviceList = ArrayList<Map<String, Any?>>()
        onStatus("仅拉取本板用到的 ${uuids.size} 种 BOM 器件…")
        for (chunk in uuids.chunked(30)) {
            val body = SimpleJson.stringify(mapOf("uuids" to chunk))
            val resp = requestJson("$BASE_URL/api/v5/devices/searchByIds", "POST", cookie, jsonBody = body, extraHeaders = extraHeaders)
                ?: continue
            for (raw in SimpleJson.asList(resp["result"]).orEmpty()) {
                SimpleJson.asObject(raw)?.let { deviceList.add(it) }
            }
        }
        return deviceList
    }

    internal fun resolveDataStr(
        dataStr: String?,
        dataStrId: String?,
        keyHex: String?,
        ivHex: String?
    ): String? {
        if (!dataStrId.isNullOrBlank()) {
            val rawBytes = downloadBinary(resolveAbsoluteUrl(dataStrId))
                ?: throw IllegalStateException("OSS 文件下载失败")
            return decryptAndInflate(rawBytes, keyHex, ivHex)
        }
        return dataStr?.takeIf { it.isNotBlank() }
    }

    private fun downloadBinary(urlStr: String): ByteArray? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("Content-Type", "text/plain;charset=UTF-8")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Streams AES-GCM decrypted + GZIP inflated `.epru` chunk directly into `EpruStreamingParser`
     * without ever materializing the full decompressed text in memory (avoids OOM on large projects).
     */
    fun decryptAndStreamInto(
        payload: ByteArray,
        keyHex: String?,
        ivHex: String?,
        parser: EasyEdaPcbParser.EpruStreamingParser
    ) {
        val plainBytes = if (!keyHex.isNullOrBlank() && !ivHex.isNullOrBlank()) {
            val keyBytes = hexToBytes(keyHex)
            val ivBytes = hexToBytes(ivHex)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, ivBytes))
            cipher.doFinal(payload)
        } else {
            payload
        }

        val rawIn = ByteArrayInputStream(plainBytes)
        val textStream = if (plainBytes.size >= 2 &&
            plainBytes[0] == 0x1F.toByte() &&
            plainBytes[1] == 0x8B.toByte()
        ) {
            GZIPInputStream(rawIn, 16 * 1024)
        } else {
            rawIn
        }
        textStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            parser.feedReader(reader)
        }
    }

    /**
     * Decrypts EasyEDA Pro cloud payload (AES-GCM-128bit tag + GZIP) into UTF-8 text.
     * Supports 12-byte and 16-byte hex IVs (including dashed UUIDs) just like WebCrypto.
     */
    fun decryptAndInflate(payload: ByteArray, keyHex: String?, ivHex: String?): String {
        val plainBytes = if (!keyHex.isNullOrBlank() && !ivHex.isNullOrBlank()) {
            val keyBytes = hexToBytes(keyHex)
            val ivBytes = hexToBytes(ivHex)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, ivBytes))
            cipher.doFinal(payload)
        } else {
            payload
        }

        val finalBytes = if (plainBytes.size >= 2 &&
            plainBytes[0] == 0x1F.toByte() &&
            plainBytes[1] == 0x8B.toByte()
        ) {
            GZIPInputStream(ByteArrayInputStream(plainBytes)).use { it.readBytes() }
        } else {
            plainBytes
        }
        return finalBytes.toString(StandardCharsets.UTF_8)
    }

    /** Matches JS `e.match(/[\da-f]{2}/gi)` — ignores hyphens/whitespace in UUIDs. */
    internal fun hexToBytes(hex: String): ByteArray {
        val clean = buildString(hex.length) {
            for (c in hex) {
                if (c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F') append(c)
            }
        }
        val len = clean.length / 2
        val out = ByteArray(len)
        for (i in 0 until len) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun extractHistoryList(resp: Map<String, Any?>?): List<Map<String, Any?>> {
        if (resp == null || SimpleJson.asBoolean(resp["success"]) == false) return emptyList()
        val res = resp["result"]
        val rawList = SimpleJson.asList(res)
            ?: SimpleJson.asList(SimpleJson.asObject(res)?.get("lists"))
            ?: SimpleJson.asList(SimpleJson.asObject(res)?.get("list"))
            ?: emptyList()
        return rawList.mapNotNull { SimpleJson.asObject(it) }
    }

    private fun resolveAbsoluteUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        return if (trimmed.startsWith("/")) "$BASE_URL$trimmed" else "$BASE_URL/$trimmed"
    }

    private fun extractKeys(node: Any?): List<String> = when (node) {
        is Map<*, *> -> node.keys.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
        is List<*> -> node.mapNotNull { SimpleJson.asString(it)?.takeIf { s -> s.isNotBlank() } }
        else -> emptyList()
    }

    private fun parseTimestamp(raw: Any?): Long {
        val num = SimpleJson.asLong(raw)
        if (num != null && num > 0L) {
            return if (num < 10_000_000_000L) num * 1000L else num
        }
        return 0L
    }

    private fun requestJson(
        url: String,
        method: String,
        cookie: String,
        jsonBody: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): Map<String, Any?>? {
        val conn = openConnection(url, method, cookie, extraHeaders)
        return try {
            if (jsonBody != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json;charset=UTF-8")
                conn.outputStream.use { it.write(jsonBody.toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code == 401 || code == 403) {
                throw IllegalStateException("登录状态已失效，请重新登录嘉立创")
            }
            if (text.isBlank()) return null
            SimpleJson.asObject(runCatching { SimpleJson.parse(text) }.getOrNull())
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(
        url: String,
        method: String,
        cookie: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("Origin", BASE_URL)
            setRequestProperty("Referer", EDITOR_URL)
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            if (cookie.isNotBlank()) {
                setRequestProperty("Cookie", cookie)
            }
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }
    }
}
