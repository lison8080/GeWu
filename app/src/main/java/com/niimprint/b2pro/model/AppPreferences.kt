package com.niimprint.b2pro.model

import android.content.Context
import com.niimprint.b2pro.protocol.DitherMode
import com.niimprint.b2pro.protocol.LabelType
import com.niimprint.b2pro.protocol.PrintJobConfig

enum class AppThemeMode(val labelZh: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色")
}

data class LastPrinterRecord(
    val name: String,
    val address: String
)

class AppPreferences(context: Context) {

    private val prefs = context.getSharedPreferences("qingyin_pro_prefs_v1", Context.MODE_PRIVATE)

    fun loadThemeMode(): AppThemeMode {
        val raw = prefs.getString(KEY_THEME, AppThemeMode.SYSTEM.name)
        return runCatching { AppThemeMode.valueOf(raw ?: "") }.getOrDefault(AppThemeMode.SYSTEM)
    }

    fun saveThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun loadLastPrinter(): LastPrinterRecord? {
        val addr = prefs.getString(KEY_LAST_MAC, null)?.takeIf { it.isNotBlank() } ?: return null
        val name = prefs.getString(KEY_LAST_NAME, null)?.takeIf { it.isNotBlank() } ?: "精臣 B2 Pro"
        return LastPrinterRecord(name = name, address = addr)
    }

    fun loadKnownPrinterAddresses(): Set<String> {
        val saved = prefs.getStringSet(KEY_KNOWN_MACS, null)?.toMutableSet() ?: mutableSetOf()
        prefs.getString(KEY_LAST_MAC, null)?.takeIf { it.isNotBlank() }?.let { saved.add(it.uppercase()) }
        return saved
    }

    fun saveLastPrinter(name: String, address: String) {
        val upper = address.uppercase()
        val known = loadKnownPrinterAddresses().toMutableSet()
        known.add(upper)
        prefs.edit()
            .putString(KEY_LAST_NAME, name)
            .putString(KEY_LAST_MAC, upper)
            .putStringSet(KEY_KNOWN_MACS, known)
            .apply()
    }

    fun loadAutoConnectKnown(): Boolean = prefs.getBoolean(KEY_AUTO_CONNECT, true)
    fun saveAutoConnectKnown(enabled: Boolean) = prefs.edit().putBoolean(KEY_AUTO_CONNECT, enabled).apply()

    fun loadPrintConfig(): PrintJobConfig {
        val density = prefs.getInt(KEY_DENSITY, 3).coerceIn(1, 5)
        val labelType = LabelType.fromCode(prefs.getInt(KEY_LABEL_TYPE, LabelType.WITH_GAPS.code))
        val dither = runCatching {
            DitherMode.valueOf(prefs.getString(KEY_DITHER, DitherMode.THRESHOLD.name) ?: "")
        }.getOrDefault(DitherMode.THRESHOLD)
        val threshold = prefs.getInt(KEY_THRESHOLD, 148).coerceIn(40, 220)
        val speed = prefs.getInt(KEY_SPEED, 0).coerceIn(0, 1)
        val mirror = prefs.getBoolean(KEY_MIRROR, false)
        return PrintJobConfig(
            density = density,
            labelType = labelType,
            ditherMode = dither,
            threshold = threshold,
            copies = 1,
            speed = speed,
            mirrorHorizontal = mirror
        )
    }

    fun savePrintConfig(cfg: PrintJobConfig) {
        prefs.edit()
            .putInt(KEY_DENSITY, cfg.density)
            .putInt(KEY_LABEL_TYPE, cfg.labelType.code)
            .putString(KEY_DITHER, cfg.ditherMode.name)
            .putInt(KEY_THRESHOLD, cfg.threshold)
            .putInt(KEY_SPEED, cfg.speed)
            .putBoolean(KEY_MIRROR, cfg.mirrorHorizontal)
            .apply()
    }

    fun loadLcscCutLines(): Boolean = prefs.getBoolean(KEY_LCSC_CUT_LINES, true)
    fun saveLcscCutLines(show: Boolean) = prefs.edit().putBoolean(KEY_LCSC_CUT_LINES, show).apply()

    fun loadLcscRotatePm(): Boolean = prefs.getBoolean(KEY_LCSC_ROTATE_PM, true)
    fun saveLcscRotatePm(rotate: Boolean) = prefs.edit().putBoolean(KEY_LCSC_ROTATE_PM, rotate).apply()

    fun loadScanAutoWrite(): Boolean = prefs.getBoolean(KEY_SCAN_AUTO_WRITE, false)
    fun saveScanAutoWrite(enabled: Boolean) = prefs.edit().putBoolean(KEY_SCAN_AUTO_WRITE, enabled).apply()

    companion object {
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LAST_NAME = "last_printer_name"
        private const val KEY_LAST_MAC = "last_printer_mac"
        private const val KEY_KNOWN_MACS = "known_printer_macs"
        private const val KEY_AUTO_CONNECT = "auto_connect_known"
        private const val KEY_DENSITY = "print_density"
        private const val KEY_LABEL_TYPE = "print_label_type"
        private const val KEY_DITHER = "print_dither"
        private const val KEY_THRESHOLD = "print_threshold"
        private const val KEY_SPEED = "print_speed"
        private const val KEY_MIRROR = "print_mirror"
        private const val KEY_LCSC_CUT_LINES = "lcsc_cut_lines"
        private const val KEY_LCSC_ROTATE_PM = "lcsc_rotate_pm"
        private const val KEY_SCAN_AUTO_WRITE = "lcsc_scan_auto_write"
    }
}
