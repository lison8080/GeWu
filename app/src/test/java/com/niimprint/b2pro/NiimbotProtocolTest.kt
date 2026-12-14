package com.niimprint.b2pro

import com.niimprint.b2pro.cloud.JlcCloudClient
import com.niimprint.b2pro.cloud.LanSyncEngine
import com.niimprint.b2pro.model.BackupManager
import com.niimprint.b2pro.model.BarcodeFormat
import com.niimprint.b2pro.model.BatchVariableResolver
import com.niimprint.b2pro.model.BoxLabelTemplate
import com.niimprint.b2pro.model.BoxRestoreCheck
import com.niimprint.b2pro.model.DeletedBoxEntry
import com.niimprint.b2pro.model.DeletedMaterialEntry
import com.niimprint.b2pro.model.DeletedPcbEntry
import com.niimprint.b2pro.model.EasyEdaPcbParser
import com.niimprint.b2pro.model.LabelDocument
import com.niimprint.b2pro.model.LcscMaterialSlot
import com.niimprint.b2pro.model.LcscQrCodec
import com.niimprint.b2pro.model.LcscQuadSheet
import com.niimprint.b2pro.model.MaterialLabelTemplate
import com.niimprint.b2pro.model.MaterialRestoreCheck
import com.niimprint.b2pro.model.PcbInventoryMatcher
import com.niimprint.b2pro.model.PcbProjectRepository
import com.niimprint.b2pro.model.PcbRestoreCheck
import com.niimprint.b2pro.model.PrintScanResolution
import com.niimprint.b2pro.model.QrCodeElement
import com.niimprint.b2pro.model.QrEccLevel
import com.niimprint.b2pro.model.RecycleBinConflictChecker
import com.niimprint.b2pro.model.StorageBox
import com.niimprint.b2pro.model.StoredMaterial
import com.niimprint.b2pro.model.TemplateRepository
import com.niimprint.b2pro.model.TextElement
import com.niimprint.b2pro.protocol.NiimbotPacketFactory
import com.niimprint.b2pro.protocol.PageColorType
import com.niimprint.b2pro.protocol.PacketStreamParser
import com.niimprint.b2pro.protocol.PrinterModelRegistry
import com.niimprint.b2pro.protocol.RequestCmd
import com.niimprint.b2pro.render.BarcodeQrEngine
import com.niimprint.b2pro.update.AppUpdater
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NiimbotProtocolTest {

    @Test
    fun connectPacketMatchesExactProtocolBytes() {
        val bytes = NiimbotPacketFactory.connect().toBytes()
        val expected = byteArrayOf(
            0x03, 0x55, 0x55, 0xC1.toByte(), 0x01, 0x01, 0xC1.toByte(), 0xAA.toByte(), 0xAA.toByte()
        )
        assertArrayEquals(expected, bytes)
    }

    @Test
    fun protocolV4PrintStartAndPageSizeFrames() {
        val start = NiimbotPacketFactory.printStartV4(totalPages = 3, pageColor = PageColorType.GRAYSCALE, speed = 1)
        assertEquals(RequestCmd.PRINT_START, start.command)
        assertEquals(9, start.data.size)
        assertEquals(0x00.toByte(), start.data[0])
        assertEquals(0x03.toByte(), start.data[1])
        assertEquals(PageColorType.GRAYSCALE.code.toByte(), start.data[6])
        assertEquals(0x01.toByte(), start.data[7])

        val size = NiimbotPacketFactory.setPageSizeV4(rows = 354, cols = 576, copies = 2)
        assertEquals(13, size.data.size)
        assertEquals(0x01.toByte(), size.data[0])
        assertEquals(0x62.toByte(), size.data[1]) // 354 = 0x0162
        assertEquals(0x02.toByte(), size.data[2])
        assertEquals(0x40.toByte(), size.data[3]) // 576 = 0x0240
        assertEquals(0x00.toByte(), size.data[4])
        assertEquals(0x02.toByte(), size.data[5])
    }

    @Test
    fun streamParserHandlesFragmentedAndConcatenatedFrames() {
        val p1 = NiimbotPacketFactory.setDensity(3).toBytes()
        val p2 = NiimbotPacketFactory.printEnd().toBytes()
        val combined = p1 + p2
        val parser = PacketStreamParser()

        val partA = combined.copyOfRange(0, 5)
        val partB = combined.copyOfRange(5, combined.size)
        assertEquals(0, parser.feed(partA).size)
        val parsed = parser.feed(partB)
        assertEquals(2, parsed.size)
        assertEquals(RequestCmd.SET_DENSITY, parsed[0].command)
        assertEquals(RequestCmd.PRINT_END, parsed[1].command)
    }

    @Test
    fun b2ProRegistryAndGrayscalePacketEncoding() {
        val spec = PrinterModelRegistry.findById(6912, 5)
        assertEquals("精臣 B2 Pro", spec.name)
        assertEquals(300, spec.dpi)
        assertTrue(spec.supportsGrayscale)

        // 576px grayscale = 288 packed bytes -> needs 16-bit length header
        val grayRow = ByteArray(288) { 0xFF.toByte() }
        val pkt = NiimbotPacketFactory.printGrayRow(row = 10, repeat = 2, grayRowBytes = grayRow)
        val raw = pkt.toBytes()
        assertEquals(0x55.toByte(), raw[0])
        assertEquals(0x55.toByte(), raw[1])
        assertEquals(0x8D.toByte(), raw[2])
        assertEquals(0xAA.toByte(), raw[raw.size - 1])
        assertEquals(0xAA.toByte(), raw[raw.size - 2])
    }

    @Test
    fun qrCodeAndBarcodesEncodeValidSymbols() {
        val qr = BarcodeQrEngine.encodeQr("精臣B2Pro测试123", QrEccLevel.M)
        assertTrue(qr.size >= 21)
        // Top-left finder pattern center (3,3) must be dark
        assertTrue(qr[3][3])
        assertTrue(qr[0][0])

        val ean = BarcodeQrEngine.encodeBarcode("690123456789", BarcodeFormat.EAN_13)
        assertEquals(13, ean.displayText.length)
        assertEquals("6901234567892", ean.displayText)
        assertTrue(ean.bars.size > 95)

        val c128 = BarcodeQrEngine.encodeBarcode("B2PRO-001", BarcodeFormat.CODE_128)
        assertEquals("B2PRO-001", c128.displayText)
        assertTrue(c128.bars.size > 100)

        val c39 = BarcodeQrEngine.encodeBarcode("TEST123", BarcodeFormat.CODE_39)
        assertEquals("TEST123", c39.displayText)
        assertTrue(c39.bars.isNotEmpty())
    }

    @Test
    fun batchVariableResolverSubstitutesAllFields() {
        val doc = LabelDocument(
            elements = listOf(
                TextElement(text = "资产 {N} - {2}"),
                QrCodeElement(content = "ID:{N}")
            )
        )
        val resolved = BatchVariableResolver.resolve(doc, mapOf("{N}" to "SN-0001", "{2}" to "研发部"))
        assertEquals("资产 SN-0001 - 研发部", (resolved.elements[0] as TextElement).text)
        assertEquals("ID:SN-0001", (resolved.elements[1] as QrCodeElement).content)
    }

    @Test
    fun appUpdaterNormalizesUrlAndParsesManifest() {
        assertEquals(
            "http://192.168.19.103:8899/version.json",
            AppUpdater.normalizeManifestUrl("192.168.19.103:8899")
        )
        assertEquals(
            "http://192.168.19.103:8899/version.json",
            AppUpdater.normalizeManifestUrl("http://192.168.19.103:8899/")
        )
        assertEquals(
            "https://example.com/ota/latest.json",
            AppUpdater.normalizeManifestUrl("https://example.com/ota/latest.json")
        )

        val json = """
            {
              "versionCode": 3,
              "versionName": "1.2.0",
              "apkUrl": "/download",
              "releaseNotes": "修复蓝牙重连问题",
              "sizeBytes": 16123456
            }
        """.trimIndent()
        val parsed = AppUpdater.parseReleaseJson(json, "http://192.168.19.103:8899/version.json")
        assertEquals(3, parsed.versionCode)
        assertEquals("1.2.0", parsed.versionName)
        assertEquals("http://192.168.19.103:8899/download", parsed.apkUrl)
        assertEquals("修复蓝牙重连问题", parsed.releaseNotes)
        assertEquals(16123456L, parsed.sizeBytes)
    }

    @Test
    fun lcscQrCodecParsesAndEncodesCompactFormat() {
        // Real LCSC bag QR format (unquoted keys/values + Chinese or English commas)
        val bagQr = "{pbn:PICK230512,on:SO230512,pc:C25804,pm:0603WAF1002T5E，qty:100}"
        val parsed = LcscQrCodec.parse(bagQr)
        assertEquals("0603WAF1002T5E", parsed.pm)
        assertEquals("C25804", parsed.pc)
        assertEquals("100", parsed.qty)

        // Our compact LCSC-style material QR roundtrip
        val matQr = LcscQrCodec.encodeMaterialQr("0603WAF1002T5E", "BOX01", "A1")
        assertEquals("{pm:0603WAF1002T5E,box:BOX01,slot:A1}", matQr)
        val parsedMat = LcscQrCodec.parse(matQr)
        assertTrue(parsedMat.isMaterialQr)
        assertEquals("0603WAF1002T5E", parsedMat.pm)
        assertEquals("BOX01", parsedMat.boxCode)
        assertEquals("A1", parsedMat.slotLabel)

        // Box QR roundtrip
        val boxQr = LcscQrCodec.encodeBoxQr("BOX01")
        assertEquals("{box:BOX01}", boxQr)
        val parsedBox = LcscQrCodec.parse(boxQr)
        assertTrue(parsedBox.isBoxOnlyQr)
        assertEquals("BOX01", parsedBox.boxCode)
    }

    @Test
    fun storageBoxBigSmallCellsAndTemplatesAreExact() {
        var box = StorageBox.createGrid("测试盒", "BOX09", rows = 3, cols = 4)
        assertEquals(12, box.cells.size)

        // Merge A1 + A2 into a 2x1 big cell
        val a1 = box.findCellByLabel("A1")!!
        assertTrue(box.canMergeRight(a1.id))
        box = box.mergeRight(a1.id)
        assertEquals(11, box.cells.size)
        val bigCell = box.findCellById(a1.id)!!
        assertTrue(bigCell.isBigCell)
        assertEquals(2, bigCell.colSpan)
        assertEquals(1, bigCell.rowSpan)

        // Store material into big cell & split back
        box = box.addOrUpdateMaterial(bigCell.id, "STM32F103C8T6", "C8734")
        assertEquals(1, box.totalMaterialsCount)
        box = box.splitCell(bigCell.id)
        assertEquals(12, box.cells.size)
        assertEquals(1, box.totalMaterialsCount)

        // Verify 40x30 box template has exact 30x30 QR (x=0..30) + 10x30 Box code strip (upright 0° default)
        val boxDoc = box.toBoxQrDocument()
        assertEquals(40f, boxDoc.widthMm)
        assertEquals(30f, boxDoc.heightMm)
        val qrEl = boxDoc.elements.filterIsInstance<QrCodeElement>().single()
        val txtEl = boxDoc.elements.filterIsInstance<TextElement>().single()
        assertEquals(0f, qrEl.xMm)
        assertEquals(0f, qrEl.yMm)
        assertEquals(30f, qrEl.wMm)
        assertEquals(30f, qrEl.hMm)
        assertEquals("{box:BOX09}", qrEl.content)
        assertEquals("BOX09", txtEl.text)
        assertEquals(0, txtEl.rotationDeg)
        assertEquals(35f, txtEl.xMm + txtEl.wMm / 2f)
        assertEquals(15f, txtEl.yMm + txtEl.hMm / 2f)

        // Verify 270° vertical mode also centers at (35, 15)
        val boxDoc270 = box.toBoxQrDocument(270)
        val txt270 = boxDoc270.elements.filterIsInstance<TextElement>().single()
        assertEquals(270, txt270.rotationDeg)
        assertEquals(35f, txt270.xMm + txt270.wMm / 2f)

        // Verify 40x30 quad sheet produces 4x (15x15 ECC-H QR with center slot label + PM text on right 5x15)
        val quad = LcscQuadSheet(
            slots = listOf(
                LcscMaterialSlot("PM-1", "", box.id, "BOX09", box.name, "c1", "1"),
                LcscMaterialSlot("PM-2", "", box.id, "BOX09", box.name, "c2", "2"),
                LcscMaterialSlot("PM-3", "", box.id, "BOX09", box.name, "c3", "3"),
                LcscMaterialSlot("PM-4", "", box.id, "BOX09", box.name, "c4", "4")
            ),
            showCutLines = true
        ).toLabelDocument()
        assertEquals(40f, quad.widthMm)
        assertEquals(30f, quad.heightMm)
        val qrs = quad.elements.filterIsInstance<QrCodeElement>()
        val texts = quad.elements.filterIsInstance<TextElement>()
        assertEquals(4, qrs.size)
        assertEquals(4, texts.size)
        assertTrue(qrs.all { it.wMm == 14.6f && it.hMm == 14.6f && it.eccLevel == QrEccLevel.H && it.centerLabelRotationDeg == 90 })
        assertEquals(listOf("1", "2", "3", "4"), qrs.map { it.centerLabel })

        // Verify built-in presets only keep 空白模板 (box & material QR templates now live per-StorageBox)
        val presets = TemplateRepository.builtInPresets()
        assertEquals(1, presets.size)
        assertEquals("空白模板", presets[0].name)
        assertTrue(presets[0].elements.isEmpty())

        // Verify per-box custom BoxLabelTemplate & MaterialLabelTemplate
        val customBoxTpl = BoxLabelTemplate(widthMm = 50f, heightMm = 30f, qrSizeMm = 30f, codeRotationDeg = 0)
        val customMatTpl = MaterialLabelTemplate(
            widthMm = 50f,
            heightMm = 30f,
            splitCols = 2,
            splitRows = 1,
            qrSizeMm = 20f,
            showSlotInQrCenter = true,
            showCutLines = true,
            rotatePmText = false
        )
        val customBox = StorageBox.createGrid(
            name = "大料盒",
            boxCode = "BIG50",
            rows = 2,
            cols = 2,
            numericLabels = true,
            boxTemplate = customBoxTpl,
            materialTemplate = customMatTpl
        )
        val customBoxDoc = customBox.toBoxQrDocument()
        assertEquals(50f, customBoxDoc.widthMm)
        assertEquals(30f, customBoxDoc.heightMm)

        val customSheet = LcscQuadSheet(template = customBox.materialTemplate).withSlot(
            0, LcscMaterialSlot("STM32H7", "", customBox.id, customBox.boxCode, customBox.name, "c0", "1")
        ).withSlot(
            1, LcscMaterialSlot("ESP32S3", "", customBox.id, customBox.boxCode, customBox.name, "c1", "2")
        )
        assertEquals(2, customSheet.slotCount)
        val customMatDoc = customSheet.toLabelDocument()
        assertEquals(50f, customMatDoc.widthMm)
        assertEquals(30f, customMatDoc.heightMm)
        assertEquals(2, customMatDoc.elements.filterIsInstance<QrCodeElement>().size)

        // Verify applyTemplate resizes slot list cleanly when switching boxes
        val switchedSheet = customSheet.applyTemplate(MaterialLabelTemplate(30f, 20f, 1, 1, 18f))
        assertEquals(1, switchedSheet.slotCount)
        assertEquals("STM32H7", switchedSheet.slots[0]?.pm)

        // Verify column-major cell numbering (从上到下，从左到右): 2x3 => Row0: 1,3,5; Row1: 2,4,6
        val numBox2x3 = StorageBox.createGrid("数字盒2x3", "NUM23", rows = 2, cols = 3, numericLabels = true)
        assertEquals(listOf("1", "3", "5"), (0..2).map { c -> numBox2x3.cells.first { it.row == 0 && it.col == c }.label })
        assertEquals(listOf("2", "4", "6"), (0..2).map { c -> numBox2x3.cells.first { it.row == 1 && it.col == c }.label })

        // Verify legacy row-major box (Row0: 1,2,3; Row1: 4,5,6) auto-migrates to Row0: 1,3,5; Row1: 2,4,6
        val legacyRowMajor = numBox2x3.copy(
            cells = numBox2x3.cells.sortedWith(compareBy({ it.row }, { it.col }))
                .mapIndexed { idx, cell -> cell.copy(label = (idx + 1).toString()) }
        )
        assertEquals(listOf("1", "2", "3"), (0..2).map { c -> legacyRowMajor.cells.first { it.row == 0 && it.col == c }.label })
        val migrated = legacyRowMajor.migrateLegacyRowMajorNumericIfNeeded()
        assertEquals(listOf("1", "3", "5"), (0..2).map { c -> migrated.cells.first { it.row == 0 && it.col == c }.label })
        assertEquals(listOf("2", "4", "6"), (0..2).map { c -> migrated.cells.first { it.row == 1 && it.col == c }.label })

        // Verify addRow/addColumn on numeric box stays top-to-bottom, left-to-right
        val expandedNum = numBox2x3.addRow() // now 3x3 => Row0: 1,4,7; Row1: 2,5,8; Row2: 3,6,9
        assertEquals(listOf("1", "4", "7"), (0..2).map { c -> expandedNum.cells.first { it.row == 0 && it.col == c }.label })
        assertEquals(listOf("2", "5", "8"), (0..2).map { c -> expandedNum.cells.first { it.row == 1 && it.col == c }.label })
        assertEquals(listOf("3", "6", "9"), (0..2).map { c -> expandedNum.cells.first { it.row == 2 && it.col == c }.label })

        var largeBox = StorageBox.createGrid("大件柜", "CAB01", rows = 12, cols = 30)
        assertEquals(12, largeBox.gridRows)
        assertEquals(30, largeBox.gridCols)
        assertEquals(360, largeBox.cells.size)
        assertEquals("A2", largeBox.cells.first { it.row == 1 && it.col == 0 }.label)
        assertEquals("B1", largeBox.cells.first { it.row == 0 && it.col == 1 }.label)
        assertEquals("AA1", largeBox.cells.first { it.row == 0 && it.col == 26 }.label)
        assertEquals("AD12", largeBox.cells.first { it.row == 11 && it.col == 29 }.label)
        largeBox = largeBox.addRow().addColumn()
        assertEquals(13, largeBox.gridRows)
        assertEquals(31, largeBox.gridCols)
        assertEquals(13 * 31, largeBox.cells.size)
    }

    @Test
    fun backupManagerMergesBoxesAndTemplatesWithoutDataLoss() {
        var existingBox = StorageBox.createGrid("本地盒", "BOX01", 2, 2)
        val a1 = existingBox.findCellByLabel("A1")!!
        existingBox = existingBox.addOrUpdateMaterial(a1.id, "0603-10K", "C25804")

        var incomingSameCode = StorageBox.createGrid("微信传来的盒", "box01", 2, 2)
        val inA1 = incomingSameCode.findCellByLabel("A1")!!
        val inA2 = incomingSameCode.findCellByLabel("A2")!!
        incomingSameCode = incomingSameCode
            .addOrUpdateMaterial(inA1.id, "0603-10K", "C25804")
            .addOrUpdateMaterial(inA2.id, "0603-100K", "C25803")

        val incomingNewBox = StorageBox.createGrid("新IC盒", "BOX02", 3, 3)

        val merged = BackupManager.mergeBoxes(
            existing = listOf(existingBox),
            incoming = listOf(incomingSameCode, incomingNewBox)
        )
        assertEquals(2, merged.size)
        val mergedBox1 = merged.first { it.boxCode == "BOX01" }
        assertEquals(2, mergedBox1.totalMaterialsCount)
        assertEquals("0603-100K", mergedBox1.findCellByLabel("A2")!!.items.single().pm)
        assertTrue(BackupManager.suggestedFileName().endsWith(".json"))
    }

    @Test
    fun redefineStorageBoxPreservesAllMaterialsOnExpandAndShrink() {
        var box = StorageBox.createGrid("电阻盒", "BOX10", rows = 3, cols = 4, numericLabels = true)
        val cTopLeft = box.cells.first { it.row == 0 && it.col == 0 }
        val cBottomRight = box.cells.first { it.row == 2 && it.col == 3 }
        box = box
            .addOrUpdateMaterial(cTopLeft.id, "0603-1K", "C1001")
            .addOrUpdateMaterial(cBottomRight.id, "0603-100K", "C1002")

        // 1. Expand 3x4 -> 5x6: both materials stay at exact (row, col)
        val (expanded, relocatedExpand) = box.redefine(
            newName = "大电阻盒",
            newBoxCode = "BOX10-L",
            newRows = 5,
            newCols = 6,
            newUseNumericLabels = true,
            keepMergedBigCells = true
        )
        assertEquals(0, relocatedExpand)
        assertEquals(5, expanded.gridRows)
        assertEquals(6, expanded.gridCols)
        assertEquals(30, expanded.cells.size)
        assertEquals(2, expanded.totalMaterialsCount)
        assertEquals("0603-1K", expanded.cells.first { it.row == 0 && it.col == 0 }.items.single().pm)
        assertEquals("0603-100K", expanded.cells.first { it.row == 2 && it.col == 3 }.items.single().pm)

        // 2. Shrink 5x6 -> 2x2: (2,3) falls outside bounds and must relocate into nearest valid cell (1,1) with zero loss!
        val (shrunk, relocatedShrink) = expanded.redefine(
            newRows = 2,
            newCols = 2,
            newUseNumericLabels = true,
            keepMergedBigCells = true
        )
        assertEquals(1, relocatedShrink)
        assertEquals(4, shrunk.cells.size)
        assertEquals(2, shrunk.totalMaterialsCount)
        assertEquals("0603-1K", shrunk.cells.first { it.row == 0 && it.col == 0 }.items.single().pm)
        assertEquals("0603-100K", shrunk.cells.first { it.row == 1 && it.col == 1 }.items.single().pm)
    }

    @Test
    fun easyEdaPcbParserLoadsRealEpro2AndLegacyEpro() {
        // 1. Test real .epro2 project file if present in repo root
        val sampleFile = java.io.File("../ProDoc_PCB1_2026-12-14.epro2")
        if (sampleFile.exists()) {
            val board = EasyEdaPcbParser.parseBytes(sampleFile.readBytes(), "sample")
            assertEquals("epro2", board.sourceFormat)
            assertEquals(24, board.components.size)
            assertEquals(7, board.footprints.size)
            assertEquals(269, board.traces.size)
            assertEquals(78, board.vias.size)
            assertTrue(board.widthMm in 39.5f..40.5f)
            assertTrue(board.heightMm in 29.5f..30.5f)

            // Match against a StorageBox holding 0603WAF1002T5E (R3 & R4)
            var box = StorageBox.createGrid("0603电阻盒", "BOX01", rows = 2, cols = 3, numericLabels = true)
            val cell1 = box.sortedCells().first()
            box = box.addOrUpdateMaterial(cell1.id, "0603WAF1002T5E", "C25804")
            val bom = PcbInventoryMatcher.buildBomGroups(board, listOf(box))
            assertEquals(10, bom.size)
            val matched10k = bom.first { it.pm == "0603WAF1002T5E" }
            assertEquals(2, matched10k.totalCount)
            assertTrue(matched10k.hasStock)
            assertEquals("BOX01", matched10k.boxMatches.single().boxCode)

            // Verify JSON persistence roundtrip
            val serialized = PcbProjectRepository.serializeBoard(board.copy(solderedIds = setOf(board.components.first().id)))
            val restored = PcbProjectRepository.deserializeBoard(serialized)
            assertEquals(board.components.size, restored.components.size)
            assertEquals(1, restored.solderedCount)
        }

        // 2. Test legacy EasyEDA Pro .epro ZIP format (project.json + FOOTPRINT/*.efoo + PCB/*.epcb)
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("project.json"))
            zos.write(
                """{"title":"LegacyBoard","devices":{"dev1":{"title":"0603WAF1002T5E","attributes":{"Supplier Part":"C25804","Supplier Footprint":"0603","LCSC Part Name":"10k 1%"}}},"footprints":{"fp1":{"title":"R0603"}}}"""
                    .toByteArray()
            )
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("FOOTPRINT/fp1.efoo"))
            zos.write(
                (
                    """["PAD","p1",0,"",1,"1",-30,0,0,null,["RECT",32,36,0]]""" + "\n" +
                        """["PAD","p2",0,"",1,"2",30,0,0,null,["RECT",32,36,0]]"""
                    ).toByteArray()
            )
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("PCB/pcb1.epcb"))
            zos.write(
                (
                    """["POLY","out1",0,"",11,10,[0,0,"L",1000,0,1000,800,0,800,0,0]]""" + "\n" +
                        """["COMPONENT","c1",0,1,500,400,90,{"Unique ID":"u1"}]""" + "\n" +
                        """["ATTR","a1",0,"c1",3,500,450,"Designator","R1"]""" + "\n" +
                        """["ATTR","a2",0,"c1",3,null,null,"Footprint","fp1"]""" + "\n" +
                        """["ATTR","a3",0,"c1",3,null,null,"Device","dev1"]""" + "\n" +
                        """["LINE","l1",0,"VCC",1,100,100,500,400,10]""" + "\n" +
                        """["VIA","v1",0,"GND",12,200,200,12,24]"""
                    ).toByteArray()
            )
            zos.closeEntry()
        }
        val legacyBoard = EasyEdaPcbParser.parseBytes(baos.toByteArray(), "legacy")
        assertEquals("epro", legacyBoard.sourceFormat)
        assertEquals("LegacyBoard", legacyBoard.title)
        assertEquals(1, legacyBoard.components.size)
        assertEquals("R1", legacyBoard.components.single().designator)
        assertEquals("0603WAF1002T5E", legacyBoard.components.single().pm)
        assertEquals("C25804", legacyBoard.components.single().lcscCode)
        assertEquals(2, legacyBoard.footprints["fp1"]?.pads?.size)
        assertEquals(1, legacyBoard.traces.size)
        assertEquals(1, legacyBoard.vias.size)
    }

    @Test
    fun jlcCloudAesGcmGzipDecryptAndCloudPcbParseWorkEndToEnd() {
        val samplePcbText = """{"type":"POLY","id":"o1"}||{"layerId":11,"width":10,"path":[0,0,"L",1000,0,1000,600,0,600,0,0]}|
{"type":"COMPONENT","id":"c1"}||{"layerId":1,"x":400,"y":300,"angle":0,"attrs":{}}|
{"type":"ATTR","id":"a1"}||{"parentId":"c1","key":"Designator","value":"U1"}|
{"type":"ATTR","id":"a2"}||{"parentId":"c1","key":"Footprint","value":"fp_u1"}|
{"type":"ATTR","id":"a3"}||{"parentId":"c1","key":"Device","value":"dev_u1"}|"""

        // Encrypt using AES-GCM + GZIP exactly like pro.lceda.cn OSS payloads
        val gzOut = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(gzOut).use { it.write(samplePcbText.toByteArray(Charsets.UTF_8)) }
        val keyHex = "00112233445566778899aabbccddeeff"
        val ivHex = "0102030405060708090a0b0c"
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(JlcCloudClient.hexToBytes(keyHex), "AES"),
            javax.crypto.spec.GCMParameterSpec(128, JlcCloudClient.hexToBytes(ivHex))
        )
        val encrypted = cipher.doFinal(gzOut.toByteArray())

        val decrypted = JlcCloudClient.decryptAndInflate(encrypted, keyHex, ivHex)
        assertEquals(samplePcbText, decrypted)

        val fpText = """{"type":"PAD","id":"p1"}||{"num":"1","layerId":1,"centerX":-20,"centerY":0,"padAngle":0,"defaultPad":{"padType":"RECT","width":24,"height":24,"radius":0}}|"""
        val devMeta = mapOf(
            "uuid" to "dev_u1",
            "title" to "ESP32-S3-WROOM-1",
            "attributes" to mapOf(
                "Supplier Part" to "C2913202",
                "Supplier Footprint" to "SMD-41P",
                "LCSC Part Name" to "WiFi+BLE MCU"
            )
        )
        val cloudBoard = EasyEdaPcbParser.parseCloudPcb(
            title = "云端测试板",
            pcbDataStr = decrypted,
            footprintDataMap = mapOf("fp_u1" to ("SMD-41P" to fpText)),
            deviceMetaList = listOf(devMeta)
        )
        assertEquals("cloud", cloudBoard.sourceFormat)
        assertEquals("云端测试板", cloudBoard.title)
        assertEquals(1, cloudBoard.components.size)
        assertEquals("U1", cloudBoard.components.single().designator)
        assertEquals("ESP32-S3-WROOM-1", cloudBoard.components.single().pm)
        assertEquals("C2913202", cloudBoard.components.single().lcscCode)
        assertEquals(1, cloudBoard.footprints["fp_u1"]?.pads?.size)

        // Verify v4 multi-PCB .epru parsing + incremental DELETE + 16-byte dashed UUID IV AES-GCM
        val multiPcbEpru = """{"type":"DOCHEAD","ticket":1}||{"docType":"DEVICE","uuid":"dev1"}|
{"type":"META","ticket":1}||{"title":"0603WAF1002T5E","attributes":{"Supplier Part":"C25804","Supplier Footprint":"0603"}}|
{"type":"DOCHEAD","ticket":2}||{"docType":"PCB","uuid":"pcb_a"}|
{"type":"META","ticket":2}||{"title":"主控板"}|
{"type":"POLY","id":"o1"}||{"layerId":11,"width":10,"path":[0,0,"L",1000,0,1000,500,0,500,0,0]}|
{"type":"COMPONENT","id":"c1"}||{"layerId":1,"x":200,"y":200,"angle":0,"attrs":{}}|
{"type":"ATTR","id":"a1"}||{"parentId":"c1","key":"Designator","value":"R1"}|
{"type":"ATTR","id":"a2"}||{"parentId":"c1","key":"Device","value":"dev1"}|
{"type":"COMPONENT","id":"c_del"}||{"layerId":1,"x":300,"y":200,"angle":0,"attrs":{}}|
{"type":"DELETE","id":"c_del"}||null|
{"type":"DOCHEAD","ticket":3}||{"docType":"PCB","uuid":"pcb_b"}|
{"type":"META","ticket":3}||{"title":"按键小板"}|
{"type":"POLY","id":"o2"}||{"layerId":11,"width":10,"path":[0,0,"L",600,0,600,400,0,400,0,0]}|
{"type":"COMPONENT","id":"c2"}||{"layerId":1,"x":100,"y":100,"angle":0,"attrs":{}}|
{"type":"ATTR","id":"a3"}||{"parentId":"c2","key":"Designator","value":"R2"}|
{"type":"ATTR","id":"a4"}||{"parentId":"c2","key":"Device","value":"dev1"}|"""

        val gzOut2 = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(gzOut2).use { it.write(multiPcbEpru.toByteArray(Charsets.UTF_8)) }
        val uuidIv = "a1b2c3d4-e5f6-0708-090a-0b0c0d0e0f10"
        val cipher2 = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher2.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(JlcCloudClient.hexToBytes(keyHex), "AES"),
            javax.crypto.spec.GCMParameterSpec(128, JlcCloudClient.hexToBytes(uuidIv))
        )
        val decryptedMulti = JlcCloudClient.decryptAndInflate(cipher2.doFinal(gzOut2.toByteArray()), keyHex, uuidIv)
        val boards = EasyEdaPcbParser.parseAllPcbsFromEpru(decryptedMulti, "多板工程")
        assertEquals(2, boards.size)
        assertEquals("主控板", boards[0].title)
        assertEquals(1, boards[0].components.size) // c_del was removed by DELETE delta!
        assertEquals("R1", boards[0].components.single().designator)
        assertEquals("按键小板", boards[1].title)
        assertEquals("R2", boards[1].components.single().designator)

        // Verify streaming decrypt + skip huge BLOB/POURED records without inflating full text
        val hugeBlob = "A".repeat(300_000)
        val streamEpru = """{"type":"DOCHEAD","ticket":1}||{"docType":"BLOB","uuid":"b1"}|
{"type":"BLOB","id":"huge1"}||{"content":"$hugeBlob"}|
$multiPcbEpru"""
        val gzOut3 = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(gzOut3).use { it.write(streamEpru.toByteArray(Charsets.UTF_8)) }
        val cipher3 = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher3.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(JlcCloudClient.hexToBytes(keyHex), "AES"),
            javax.crypto.spec.GCMParameterSpec(128, JlcCloudClient.hexToBytes(uuidIv))
        )
        val streamParser = EasyEdaPcbParser.EpruStreamingParser()
        JlcCloudClient.decryptAndStreamInto(cipher3.doFinal(gzOut3.toByteArray()), keyHex, uuidIv, streamParser)
        val streamedBoards = streamParser.buildBoards("流式工程")
        assertEquals(2, streamedBoards.size)
        assertEquals("主控板", streamedBoards[0].title)
        assertEquals("按键小板", streamedBoards[1].title)

        // Verify targeted single-PCB streaming filter only keeps requested PCB UUID
        val targetOnly = EasyEdaPcbParser.parseAllPcbsFromEpru(streamEpru, "流式工程", targetPcbUuid = "pcb_b")
        assertEquals(1, targetOnly.size)
        assertEquals("pcb_b", targetOnly.single().id)
        assertEquals("按键小板", targetOnly.single().title)
    }

    @Test
    fun lanSyncServerAndClientTransferBackupOverLoopback() {
        assertEquals("http://192.168.1.10:18899/backup.json", LanSyncEngine.normalizeBackupUrl("192.168.1.10"))
        assertEquals("http://192.168.1.10:9000/backup.json", LanSyncEngine.normalizeBackupUrl("192.168.1.10:9000"))
        assertEquals("http://192.168.1.10:18899/backup.json", LanSyncEngine.normalizeBackupUrl("http://192.168.1.10:18899/backup.json"))

        val beacon = LanSyncEngine.buildBeaconJson("TestPhone", "192.168.1.20", 18899, 3, 25, 2, pcbCount = 4, hasJlcSession = true)
        val parsedPeer = LanSyncEngine.parseBeaconJson(beacon)!!
        assertEquals("TestPhone", parsedPeer.deviceName)
        assertEquals("192.168.1.20", parsedPeer.ip)
        assertEquals(18899, parsedPeer.port)
        assertEquals(3, parsedPeer.boxCount)
        assertEquals(25, parsedPeer.materialCount)
        assertEquals(4, parsedPeer.pcbCount)
        assertTrue(parsedPeer.hasJlcSession)

        // Verify PCB merge unions soldering progress across devices without losing checkmarks
        val b1 = EasyEdaPcbParser.parseAllPcbsFromEpru(
            """{"type":"DOCHEAD","ticket":1}||{"docType":"PCB","uuid":"p1"}|
{"type":"META","ticket":1}||{"title":"BoardA"}|
{"type":"POLY","id":"o1"}||{"layerId":11,"width":10,"path":[0,0,"L",500,0,500,500,0,500,0,0]}|
{"type":"COMPONENT","id":"c1"}||{"layerId":1,"x":100,"y":100,"angle":0,"attrs":{}}|
{"type":"COMPONENT","id":"c2"}||{"layerId":1,"x":200,"y":100,"angle":0,"attrs":{}}|""",
            "BoardA"
        ).single()
        val mergedBoards = BackupManager.mergePcbBoards(
            existing = listOf(b1.copy(solderedIds = setOf("c1"))),
            incoming = listOf(b1.copy(solderedIds = setOf("c2")))
        )
        assertEquals(1, mergedBoards.size)
        assertEquals(setOf("c1", "c2"), mergedBoards.single().solderedIds)

        // Spin up real embedded ShareServer and fetch over loopback HTTP (including dynamic payload update)
        val samplePayload = """{"app":"QingYinPro","schemaVersion":2,"boxes":[],"userTemplates":[],"pcbBoards":[]}"""
        var downloads = 0
        val server = LanSyncEngine.ShareServer(
            initialBackupJsonBytes = samplePayload.toByteArray(Charsets.UTF_8),
            deviceName = "UnitTestPhone",
            initialBoxCount = 1,
            initialMaterialCount = 5,
            initialTemplateCount = 0,
            initialPcbCount = 2,
            initialHasJlcSession = true,
            onDownloadCountChanged = { downloads = it }
        )
        try {
            val (_, port) = server.start()
            val fetched = LanSyncEngine.fetchBackupJson("127.0.0.1:$port")
            assertEquals(samplePayload, fetched)
            assertEquals(1, downloads)
        } finally {
            server.stop()
        }
    }

    @Test
    fun storageBoxRemoveRowColAndGrayArchiveRestoreWorkCleanly() {
        var box = StorageBox.createGrid("测试盒", "B99", rows = 3, cols = 3, numericLabels = true)
        val firstCell = box.sortedCells().first()
        box = box.addOrUpdateMaterial(firstCell.id, "0603WAF1002T5E", "C25804", "10K")
        assertEquals(1, box.totalMaterialsCount)

        // Delete material -> turns gray archived while preserving previous material info
        val matId = box.findCellById(firstCell.id)!!.items.single().id
        box = box.removeMaterial(firstCell.id, matId)
        assertEquals(0, box.totalMaterialsCount)
        val grayCell = box.findCellById(firstCell.id)!!
        assertTrue(grayCell.isGrayArchived)
        assertEquals("0603WAF1002T5E", grayCell.archivedItems.single().pm)

        // Restore archived material -> back to active inventory
        box = box.restoreArchivedMaterial(firstCell.id, grayCell.archivedItems.single().id)
        assertEquals(1, box.totalMaterialsCount)
        assertTrue(!box.findCellById(firstCell.id)!!.isGrayArchived)

        // Delete again, then write a brand new material -> overwrites & clears gray archived history
        val matId2 = box.findCellById(firstCell.id)!!.items.single().id
        box = box.removeMaterial(firstCell.id, matId2)
        assertTrue(box.findCellById(firstCell.id)!!.isGrayArchived)
        box = box.addOrUpdateMaterial(firstCell.id, "CC0603KRX7R9BB104", "C14663")
        val overwrittenCell = box.findCellById(firstCell.id)!!
        assertTrue(overwrittenCell.archivedItems.isEmpty())
        assertEquals("CC0603KRX7R9BB104", overwrittenCell.items.single().pm)

        // Remove row & remove column shrink grid cleanly and preserve all materials
        val (afterRow, _) = box.removeRow()
        assertEquals(2, afterRow.gridRows)
        assertEquals(3, afterRow.gridCols)
        assertEquals(1, afterRow.totalMaterialsCount)

        val (afterCol, _) = afterRow.removeColumn()
        assertEquals(2, afterCol.gridRows)
        assertEquals(2, afterCol.gridCols)
        assertEquals(1, afterCol.totalMaterialsCount)
    }

    @Test
    fun recycleBinConflictCheckerDetectsBoxMaterialAndPcbConflicts() {
        // 1. Box restore conflict & unique boxCode suggestion
        val activeBox1 = StorageBox.createGrid("电阻盒", "B01", rows = 2, cols = 2, numericLabels = true)
        val activeBox2 = StorageBox.createGrid("电容盒", "B01-2", rows = 2, cols = 2, numericLabels = true)
        val deletedCleanBox = DeletedBoxEntry(box = StorageBox.createGrid("IC盒", "B05", rows = 2, cols = 2, numericLabels = true))
        val deletedConflictBox = DeletedBoxEntry(box = StorageBox.createGrid("旧电阻盒", "B01", rows = 2, cols = 2, numericLabels = true))

        assertTrue(RecycleBinConflictChecker.checkBoxRestore(deletedCleanBox, listOf(activeBox1, activeBox2)) is BoxRestoreCheck.NoConflict)
        val boxCheck = RecycleBinConflictChecker.checkBoxRestore(deletedConflictBox, listOf(activeBox1, activeBox2))
        assertTrue(boxCheck is BoxRestoreCheck.BoxCodeConflict)
        boxCheck as BoxRestoreCheck.BoxCodeConflict
        assertEquals(activeBox1.id, boxCheck.existingBox.id)
        assertEquals("B01-3", boxCheck.suggestedNewCode)

        // 2. Material restore: CleanRestore, SamePmInCell, CellOccupiedByOther, SourceMissing
        val cell1 = activeBox1.sortedCells().first()
        val sampleMat = StoredMaterial(pm = "0603WAF1002T5E", pc = "C25804")
        val deletedMatEntry = DeletedMaterialEntry(
            material = sampleMat,
            sourceBoxId = activeBox1.id,
            sourceBoxName = activeBox1.name,
            sourceBoxCode = activeBox1.boxCode,
            sourceCellId = cell1.id,
            sourceCellLabel = cell1.label
        )

        // 2a. Clean restore when cell is empty
        val cleanMatCheck = RecycleBinConflictChecker.checkMaterialRestore(
            entry = deletedMatEntry,
            activeBoxes = listOf(activeBox1),
            deletedBoxes = emptyList()
        )
        assertTrue(cleanMatCheck is MaterialRestoreCheck.CleanRestore)

        // 2b. SamePmInCell when cell already has same PM
        val boxWithSamePm = activeBox1.addOrUpdateMaterial(cell1.id, "0603WAF1002T5E", "C25804")
        val samePmCheck = RecycleBinConflictChecker.checkMaterialRestore(
            entry = deletedMatEntry,
            activeBoxes = listOf(boxWithSamePm),
            deletedBoxes = emptyList()
        )
        assertTrue(samePmCheck is MaterialRestoreCheck.SamePmInCell)

        // 2c. CellOccupiedByOther when cell holds a different PM
        val boxWithOtherPm = activeBox1.addOrUpdateMaterial(cell1.id, "CC0603KRX7R9BB104", "C14663")
        val occupiedCheck = RecycleBinConflictChecker.checkMaterialRestore(
            entry = deletedMatEntry,
            activeBoxes = listOf(boxWithOtherPm),
            deletedBoxes = emptyList()
        )
        assertTrue(occupiedCheck is MaterialRestoreCheck.CellOccupiedByOther)
        assertEquals("CC0603KRX7R9BB104", (occupiedCheck as MaterialRestoreCheck.CellOccupiedByOther).occupyingItems.single().pm)

        // 2d. SourceMissing when box is deleted and resides in Recycle Bin
        val trashedSourceEntry = DeletedBoxEntry(box = activeBox1)
        val missingBoxCheck = RecycleBinConflictChecker.checkMaterialRestore(
            entry = deletedMatEntry,
            activeBoxes = listOf(activeBox2),
            deletedBoxes = listOf(trashedSourceEntry)
        )
        assertTrue(missingBoxCheck is MaterialRestoreCheck.SourceMissing)
        assertEquals(trashedSourceEntry.id, (missingBoxCheck as MaterialRestoreCheck.SourceMissing).deletedSourceBoxEntry?.id)

        // 3. PCB restore: NoConflict vs ExistingPcbConflict
        val pcbA = EasyEdaPcbParser.parseAllPcbsFromEpru(
            """{"type":"DOCHEAD","ticket":1}||{"docType":"PCB","uuid":"pcb_1"}|
{"type":"META","ticket":1}||{"title":"电源板"}|
{"type":"POLY","id":"o1"}||{"layerId":11,"width":10,"path":[0,0,"L",500,0,500,500,0,500,0,0]}|
{"type":"COMPONENT","id":"c1"}||{"layerId":1,"x":100,"y":100,"angle":0,"attrs":{}}|""",
            "电源板"
        ).single()
        val pcbB = pcbA.copy(id = "pcb_2", title = "驱动板")

        val cleanPcbCheck = RecycleBinConflictChecker.checkPcbRestore(
            entry = DeletedPcbEntry(board = pcbB),
            activePcbs = listOf(pcbA)
        )
        assertTrue(cleanPcbCheck is PcbRestoreCheck.NoConflict)

        val conflictByTitlePcbCheck = RecycleBinConflictChecker.checkPcbRestore(
            entry = DeletedPcbEntry(board = pcbA.copy(id = "pcb_diff_id")),
            activePcbs = listOf(pcbA)
        )
        assertTrue(conflictByTitlePcbCheck is PcbRestoreCheck.ExistingPcbConflict)
        assertEquals(pcbA.id, (conflictByTitlePcbCheck as PcbRestoreCheck.ExistingPcbConflict).existingBoard.id)
    }

    @Test
    fun printPageSmartQrResolutionHandlesBoxMaterialAndExistingInventory() {
        var box1 = StorageBox.createGrid("电阻盒", "000000001", rows = 2, cols = 2, numericLabels = true)
        var box2 = StorageBox.createGrid("电容盒", "000000002", rows = 2, cols = 2, numericLabels = true)
        val box2Cell3 = box2.findCellByLabel("3")!!
        box2 = box2.addOrUpdateMaterial(box2Cell3.id, "CC0603KRX7R9BB104", "C14663")
        val allBoxes = listOf(box1, box2)

        // 1. Box QR ({box:...}) switches to that box
        val resBoxQr = LcscQrCodec.resolveForPrintPage("{box:000000002}", allBoxes, preferredBoxId = box1.id)
        assertTrue(resBoxQr is PrintScanResolution.SwitchBox)
        assertEquals(box2.id, (resBoxQr as PrintScanResolution.SwitchBox).box.id)

        // 2. Plain boxCode string also switches to that box
        val resPlainBox = LcscQrCodec.resolveForPrintPage("000000002", allBoxes, preferredBoxId = box1.id)
        assertTrue(resPlainBox is PrintScanResolution.SwitchBox)
        assertEquals(box2.id, (resPlainBox as PrintScanResolution.SwitchBox).box.id)

        // 3. Original LCSC bag QR for a part already in box2 -> auto-switches to box2 & locates cell 3
        val resExistingLcsc = LcscQrCodec.resolveForPrintPage(
            "{pbn:123,pc:C14663,pm:CC0603KRX7R9BB104,qty:100}",
            allBoxes,
            preferredBoxId = box1.id
        )
        assertTrue(resExistingLcsc is PrintScanResolution.MaterialLocated)
        resExistingLcsc as PrintScanResolution.MaterialLocated
        assertEquals(box2.id, resExistingLcsc.box.id)
        assertEquals("3", resExistingLcsc.cell.label)
        assertTrue(resExistingLcsc.matchedExistingInventory)

        // 4. Our software material QR for a part not yet active -> locates specified box & cell
        val resLabelQr = LcscQrCodec.resolveForPrintPage(
            "{pm:0603WAF1002T5E,box:000000001,slot:2}",
            allBoxes,
            preferredBoxId = box2.id
        )
        assertTrue(resLabelQr is PrintScanResolution.MaterialLocated)
        resLabelQr as PrintScanResolution.MaterialLocated
        assertEquals(box1.id, resLabelQr.box.id)
        assertEquals("2", resLabelQr.cell.label)
        assertTrue(!resLabelQr.matchedExistingInventory)

        // 5. Brand new LCSC bag QR not in any box -> NewMaterial
        val resNew = LcscQrCodec.resolveForPrintPage("{pm:STM32F103C8T6,pc:C8734}", allBoxes, preferredBoxId = box1.id)
        assertTrue(resNew is PrintScanResolution.NewMaterial)
        assertEquals("STM32F103C8T6", (resNew as PrintScanResolution.NewMaterial).pm)
    }
}
