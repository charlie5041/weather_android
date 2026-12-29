package com.charlie.weather.data

/** 停下來多久自動暫停（需要「移動時自動繼續」與體能活動權限）。 */
object AutoPause {
    /** 設定可選的分鐘數；0 是預設 */
    val OPTIONS = listOf(0, 3, 5, 10, 15)

    /** 預設：只記錄足跡 5 分鐘；直接出發久一點，避免塞車時停掉測速提醒 */
    const val RECORD_DEFAULT_MINUTES = 5
    const val DRIVE_DEFAULT_MINUTES = 10

    fun minutes(setting: Int, recordOnly: Boolean): Int = when {
        setting > 0 -> setting
        recordOnly -> RECORD_DEFAULT_MINUTES
        else -> DRIVE_DEFAULT_MINUTES
    }

    fun ms(setting: Int, recordOnly: Boolean): Long = minutes(setting, recordOnly) * 60_000L

    fun label(option: Int): String = if (option == 0) "預設" else option.toString()

    /** 設定頁的說明 */
    fun describe(setting: Int): String =
        if (setting > 0) "停下來超過 $setting 分鐘自動暫停" else "停下來超過 $RECORD_DEFAULT_MINUTES 分鐘自動暫停（直接出發 $DRIVE_DEFAULT_MINUTES 分鐘）"
}
