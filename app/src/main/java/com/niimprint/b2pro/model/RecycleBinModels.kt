package com.niimprint.b2pro.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class DeletedBoxEntry(
    val id: String = UUID.randomUUID().toString(),
    val box: StorageBox,
    val deletedAt: Long = System.currentTimeMillis()
)

data class DeletedPcbEntry(
    val id: String = UUID.randomUUID().toString(),
    val board: PcbBoard,
    val deletedAt: Long = System.currentTimeMillis()
)

data class DeletedMaterialEntry(
    val id: String = UUID.randomUUID().toString(),
    val material: StoredMaterial,
    val sourceBoxId: String,
    val sourceBoxName: String,
    val sourceBoxCode: String,
    val sourceCellId: String,
    val sourceCellLabel: String,
    val deletedAt: Long = System.currentTimeMillis()
)

data class RecycleBinState(
    val deletedBoxes: List<DeletedBoxEntry> = emptyList(),
    val deletedMaterials: List<DeletedMaterialEntry> = emptyList(),
    val deletedPcbs: List<DeletedPcbEntry> = emptyList()
) {
    val totalCount: Int get() = deletedBoxes.size + deletedMaterials.size + deletedPcbs.size
}

// ==================== Conflict Analysis ====================

sealed interface BoxRestoreCheck {
    data object NoConflict : BoxRestoreCheck
    data class BoxCodeConflict(val existingBox: StorageBox, val suggestedNewCode: String) : BoxRestoreCheck
}

enum class BoxConflictResolution {
    MERGE_INTO_EXISTING,
    RENAME_AS_NEW,
    OVERWRITE_EXISTING
}

sealed interface MaterialRestoreCheck {
    data class CleanRestore(val targetBox: StorageBox, val targetCell: StorageCell) : MaterialRestoreCheck
    data class SamePmInCell(val targetBox: StorageBox, val targetCell: StorageCell) : MaterialRestoreCheck
    data class CellOccupiedByOther(
        val targetBox: StorageBox,
        val targetCell: StorageCell,
        val occupyingItems: List<StoredMaterial>
    ) : MaterialRestoreCheck
    data class SourceMissing(val deletedSourceBoxEntry: DeletedBoxEntry?) : MaterialRestoreCheck
}

enum class MaterialConflictResolution {
    COEXIST_IN_ORIGINAL,
    REPLACE_ORIGINAL_CELL,
    UPDATE_EXISTING_PM
}

sealed interface PcbRestoreCheck {
    data object NoConflict : PcbRestoreCheck
    data class ExistingPcbConflict(val existingBoard: PcbBoard) : PcbRestoreCheck
}

enum class PcbConflictResolution {
    MERGE_SOLDER_PROGRESS,
    RESTORE_AS_COPY,
    OVERWRITE_EXISTING
}

object RecycleBinConflictChecker {

    fun checkBoxRestore(entry: DeletedBoxEntry, activeBoxes: List<StorageBox>): BoxRestoreCheck {
        val conflict = activeBoxes.firstOrNull {
            it.boxCode.equals(entry.box.boxCode, ignoreCase = true)
        } ?: return BoxRestoreCheck.NoConflict

        return BoxRestoreCheck.BoxCodeConflict(
            existingBox = conflict,
            suggestedNewCode = generateUniqueBoxCode(entry.box.boxCode, activeBoxes)
        )
    }

    fun generateUniqueBoxCode(baseCode: String, activeBoxes: List<StorageBox>): String {
        val used = activeBoxes.map { it.boxCode.trim().uppercase() }.toSet()
        val cleanBase = baseCode.trim().ifEmpty { "BOX" }
        var suffix = 2
        while (true) {
            val candidate = "$cleanBase-$suffix"
            if (candidate.uppercase() !in used) return candidate
            suffix++
        }
    }

    fun checkMaterialRestore(
        entry: DeletedMaterialEntry,
        activeBoxes: List<StorageBox>,
        deletedBoxes: List<DeletedBoxEntry>
    ): MaterialRestoreCheck {
        val targetBox = activeBoxes.firstOrNull { it.id == entry.sourceBoxId }
            ?: activeBoxes.firstOrNull { it.boxCode.equals(entry.sourceBoxCode, ignoreCase = true) }

        if (targetBox == null) {
            val trashedBox = deletedBoxes.firstOrNull {
                it.box.id == entry.sourceBoxId || it.box.boxCode.equals(entry.sourceBoxCode, ignoreCase = true)
            }
            return MaterialRestoreCheck.SourceMissing(trashedBox)
        }

        val targetCell = targetBox.findCellById(entry.sourceCellId)
            ?: targetBox.findCellByLabel(entry.sourceCellLabel)
            ?: return MaterialRestoreCheck.SourceMissing(null)

        if (targetCell.items.isEmpty()) {
            return MaterialRestoreCheck.CleanRestore(targetBox, targetCell)
        }

        val samePm = targetCell.items.any { it.pm.equals(entry.material.pm, ignoreCase = true) }
        return if (samePm) {
            MaterialRestoreCheck.SamePmInCell(targetBox, targetCell)
        } else {
            MaterialRestoreCheck.CellOccupiedByOther(targetBox, targetCell, targetCell.items)
        }
    }

    fun checkPcbRestore(entry: DeletedPcbEntry, activePcbs: List<PcbBoard>): PcbRestoreCheck {
        val conflict = activePcbs.firstOrNull {
            it.id == entry.board.id || it.title.equals(entry.board.title, ignoreCase = true)
        } ?: return PcbRestoreCheck.NoConflict
        return PcbRestoreCheck.ExistingPcbConflict(conflict)
    }
}

/**
 * Local JSON persistence for Recycle Bin (`filesDir/recycle_bin.json`).
 */
class RecycleBinRepository(context: Context) {
    private val file = File(context.filesDir, "recycle_bin.json")

    fun load(): RecycleBinState {
        if (!file.exists()) return RecycleBinState()
        return runCatching {
            val root = JSONObject(file.readText())
            val boxesArr = root.optJSONArray("deletedBoxes") ?: JSONArray()
            val deletedBoxes = (0 until boxesArr.length()).mapNotNull { i ->
                runCatching {
                    val o = boxesArr.getJSONObject(i)
                    val boxBundle = BackupManager.parseBundle(
                        JSONObject().apply {
                            put("boxes", JSONArray().apply { put(o.getJSONObject("box")) })
                            put("userTemplates", JSONArray())
                        }.toString()
                    )
                    val box = boxBundle.boxes.firstOrNull() ?: return@runCatching null
                    DeletedBoxEntry(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        box = box,
                        deletedAt = o.optLong("deletedAt", System.currentTimeMillis())
                    )
                }.getOrNull()
            }

            val matsArr = root.optJSONArray("deletedMaterials") ?: JSONArray()
            val deletedMaterials = (0 until matsArr.length()).mapNotNull { i ->
                runCatching {
                    val o = matsArr.getJSONObject(i)
                    val mObj = o.getJSONObject("material")
                    DeletedMaterialEntry(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        material = StoredMaterial(
                            id = mObj.optString("id", UUID.randomUUID().toString()),
                            pm = mObj.optString("pm"),
                            pc = mObj.optString("pc"),
                            note = mObj.optString("note"),
                            updatedAt = mObj.optLong("updatedAt", System.currentTimeMillis())
                        ),
                        sourceBoxId = o.optString("sourceBoxId"),
                        sourceBoxName = o.optString("sourceBoxName"),
                        sourceBoxCode = o.optString("sourceBoxCode"),
                        sourceCellId = o.optString("sourceCellId"),
                        sourceCellLabel = o.optString("sourceCellLabel"),
                        deletedAt = o.optLong("deletedAt", System.currentTimeMillis())
                    )
                }.getOrNull()
            }

            val pcbsArr = root.optJSONArray("deletedPcbs") ?: JSONArray()
            val deletedPcbs = (0 until pcbsArr.length()).mapNotNull { i ->
                runCatching {
                    val o = pcbsArr.getJSONObject(i)
                    val board = PcbProjectRepository.deserializeBoard(o.getJSONObject("board").toString())
                    DeletedPcbEntry(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        board = board,
                        deletedAt = o.optLong("deletedAt", System.currentTimeMillis())
                    )
                }.getOrNull()
            }

            RecycleBinState(
                deletedBoxes = deletedBoxes.sortedByDescending { it.deletedAt },
                deletedMaterials = deletedMaterials.sortedByDescending { it.deletedAt },
                deletedPcbs = deletedPcbs.sortedByDescending { it.deletedAt }
            )
        }.getOrDefault(RecycleBinState())
    }

    fun save(state: RecycleBinState) {
        val boxesArr = JSONArray()
        state.deletedBoxes.forEach { entry ->
            val serializedBox = JSONObject(
                BackupManager.serializeBundle(
                    AppBackupBundle(boxes = listOf(entry.box))
                )
            ).getJSONArray("boxes").getJSONObject(0)
            boxesArr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("deletedAt", entry.deletedAt)
                    put("box", serializedBox)
                }
            )
        }

        val matsArr = JSONArray()
        state.deletedMaterials.forEach { entry ->
            matsArr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("deletedAt", entry.deletedAt)
                    put("sourceBoxId", entry.sourceBoxId)
                    put("sourceBoxName", entry.sourceBoxName)
                    put("sourceBoxCode", entry.sourceBoxCode)
                    put("sourceCellId", entry.sourceCellId)
                    put("sourceCellLabel", entry.sourceCellLabel)
                    put("material", JSONObject().apply {
                        put("id", entry.material.id)
                        put("pm", entry.material.pm)
                        put("pc", entry.material.pc)
                        put("note", entry.material.note)
                        put("updatedAt", entry.material.updatedAt)
                    })
                }
            )
        }

        val pcbsArr = JSONArray()
        state.deletedPcbs.forEach { entry ->
            pcbsArr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("deletedAt", entry.deletedAt)
                    put("board", JSONObject(PcbProjectRepository.serializeBoard(entry.board)))
                }
            )
        }

        val root = JSONObject().apply {
            put("deletedBoxes", boxesArr)
            put("deletedMaterials", matsArr)
            put("deletedPcbs", pcbsArr)
        }
        file.writeText(root.toString())
    }
}
