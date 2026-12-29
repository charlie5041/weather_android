package com.charlie.weather.data

import android.content.Context

/** 使用者設定與通知去重用的狀態。 */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        // 沿路的騎乘體感在背景通知、車機也會算，讀一次設定就同步
        RideComfort.scooterKmh = scooterKmh
    }

    /** 機車平常的時速（km/h），算騎乘體感的風寒用 */
    var scooterKmh: Int
        get() = prefs.getInt("scooter_kmh", RideComfort.DEFAULT_SCOOTER_KMH)
        set(value) {
            prefs.edit().putInt("scooter_kmh", value).apply()
            RideComfort.scooterKmh = value
        }

    /** 保養提醒項目（JSON，見 [Maintenance]） */
    var maintenanceJson: String?
        get() = prefs.getString("maintenance_items", null)
        set(value) = prefs.edit().putString("maintenance_items", value).apply()

    /** 愛車：里程表最後的讀數（JSON，見 [Garage]） */
    var odometerJson: String?
        get() = prefs.getString("odometer", null)
        set(value) = prefs.edit().putString("odometer", value).apply()

    /** 愛車：加油、保養、費用紀錄（JSON，見 [Garage]） */
    var carRecordsJson: String?
        get() = prefs.getString("car_records", null)
        set(value) = prefs.edit().putString("car_records", value).apply()

    /** 愛車：車名（例如 Z650）；空白時顯示「我的車」 */
    var vehicleName: String
        get() = prefs.getString("vehicle_name", null).orEmpty()
        set(value) = prefs.edit().putString("vehicle_name", value).apply()

    var garage: GarageData
        get() = GarageData(
            vehicleName = vehicleName,
            odometer = Garage.odometerFromJson(odometerJson),
            items = Maintenance.fromJson(maintenanceJson),
            records = Garage.recordsFromJson(carRecordsJson),
        )
        set(value) {
            vehicleName = value.vehicleName
            odometerJson = Garage.odometerToJson(value.odometer)
            maintenanceJson = Maintenance.toJson(value.items)
            carRecordsJson = Garage.recordsToJson(value.records)
        }

    /** 足跡頁顯示「停車位置」卡；卡片上按 X 也會關掉這個開關，要到出門設定再打開 */
    var showParkingCard: Boolean
        get() = prefs.getBoolean("show_parking_card", true)
        set(value) = prefs.edit().putBoolean("show_parking_card", value).apply()

    var rainAlerts: Boolean
        get() = prefs.getBoolean("rain_alerts", NotificationPreset.DEFAULT.toggles.rain)
        set(value) = prefs.edit().putBoolean("rain_alerts", value).apply()

    var warningAlerts: Boolean
        get() = prefs.getBoolean("warning_alerts", NotificationPreset.DEFAULT.toggles.warnings)
        set(value) = prefs.edit().putBoolean("warning_alerts", value).apply()

    var morningSummary: Boolean
        get() = prefs.getBoolean("morning_summary", NotificationPreset.DEFAULT.toggles.morning)
        set(value) = prefs.edit().putBoolean("morning_summary", value).apply()

    /** 早晨天氣通知的時間（小時，0–23） */
    var morningHour: Int
        get() = prefs.getInt("morning_hour", 7)
        set(value) = prefs.edit().putInt("morning_hour", value).apply()

    /** 自訂地點（住家、公司…）也發送降雨提醒與天氣特報 */
    var placeAlerts: Boolean
        get() = prefs.getBoolean("place_alerts", NotificationPreset.DEFAULT.toggles.places)
        set(value) = prefs.edit().putBoolean("place_alerts", value).apply()

    /** 常用路線出發前的沿路天氣通知（總開關；各路線另有自己的出發提醒） */
    var routeReminders: Boolean
        get() = prefs.getBoolean("route_reminders", NotificationPreset.DEFAULT.toggles.routes)
        set(value) = prefs.edit().putBoolean("route_reminders", value).apply()

    /** 騎乘中前方 20 分鐘內會遇到雨時通知（含語音） */
    var rideRainAlerts: Boolean
        get() = prefs.getBoolean("ride_rain_alerts", NotificationPreset.DEFAULT.toggles.rideRain)
        set(value) = prefs.edit().putBoolean("ride_rain_alerts", value).apply()

    /** 騎乘結束時的「足跡已儲存」「行車提醒已結束」通知 */
    var rideEndNotices: Boolean
        get() = prefs.getBoolean("ride_end_notices", NotificationPreset.DEFAULT.toggles.rideEnd)
        set(value) = prefs.edit().putBoolean("ride_end_notices", value).apply()

    var notificationToggles: NotificationToggles
        get() = NotificationToggles(rainAlerts, warningAlerts, morningSummary, placeAlerts, routeReminders, rideRainAlerts, rideEndNotices)
        set(value) {
            rainAlerts = value.rain
            warningAlerts = value.warnings
            morningSummary = value.morning
            placeAlerts = value.places
            routeReminders = value.routes
            rideRainAlerts = value.rideRain
            rideEndNotices = value.rideEnd
        }

    /** 舊版「通勤」設定（已併入常用路線），只在遷移時讀一次 */
    val legacyCommute: LegacyCommute
        get() = LegacyCommute(
            card = prefs.getBoolean("commute_card", true),
            notify = prefs.getBoolean("commute_notify", true),
            morningHour = prefs.getInt("commute_morning_hour", Commute.MORNING_HOUR),
            eveningHour = prefs.getInt("commute_evening_hour", Commute.EVENING_HOUR),
        )

    /** 舊版通勤設定已經轉成常用路線，並清掉不再使用的設定 */
    var commuteMigrated: Boolean
        get() = prefs.getBoolean("commute_migrated", false)
        set(value) {
            prefs.edit().putBoolean("commute_migrated", value).apply {
                if (value) {
                    listOf(
                        "commute_card", "commute_notify", "commute_morning_hour", "commute_evening_hour",
                        "commute_route_key", "commute_route_minutes", "commute_route_at", "last_commute_notified",
                    ).forEach(::remove)
                }
            }.apply()
        }

    /** 沿路天氣沿路線取樣的間距（公里） */
    var routeStepKm: Int
        get() = prefs.getInt("route_step_km", RoutePlanner.STEP_KM.toInt())
        set(value) = prefs.edit().putInt("route_step_km", value).apply()

    /** "C" 或 "F" */
    var temperatureUnit: String
        get() = prefs.getString("temperature_unit", "C") ?: "C"
        set(value) = prefs.edit().putString("temperature_unit", value).apply()

    /** "KMH"、"MS" 或 "BEAUFORT" */
    var windUnit: String
        get() = prefs.getString("wind_unit", "KMH") ?: "KMH"
        set(value) = prefs.edit().putString("wind_unit", value).apply()

    /** 測速照相提醒：沿路天氣列出、騎乘中與行車提醒接近時提醒（行車提醒也依這個開關） */
    var speedCameras: Boolean
        get() = prefs.getBoolean("speed_cameras", true)
        set(value) = prefs.edit().putBoolean("speed_cameras", value).apply()

    /** 第一次使用的出門設定（交通方式、住家公司、上下班時間）做過或跳過了 */
    var setupDone: Boolean
        get() = prefs.getBoolean("setup_done", false)
        set(value) = prefs.edit().putBoolean("setup_done", value).apply()

    /** 出門設定選的交通方式：查新路線、建立上下班路線的預設值 */
    var defaultTravelMode: TravelMode
        get() = prefs.getString("default_travel_mode", null)?.let { name -> TravelMode.entries.firstOrNull { it.name == name } } ?: TravelMode.SCOOTER
        set(value) = prefs.edit().putString("default_travel_mode", value.name).apply()

    /** App 內的騎乘中畫面開著時保持螢幕開啟（較耗電） */
    var keepScreenOnRiding: Boolean
        get() = prefs.getBoolean("keep_screen_on_riding", false)
        set(value) = prefs.edit().putBoolean("keep_screen_on_riding", value).apply()

    /** 記錄足跡時停下來自動暫停，偵測到開始移動就自動繼續（需要體能活動權限） */
    var autoResume: Boolean
        get() = prefs.getBoolean("auto_resume", true)
        set(value) = prefs.edit().putBoolean("auto_resume", value).apply()

    /** 停下來幾分鐘自動暫停；0 是預設（記錄足跡 5 分鐘、直接出發 10 分鐘） */
    var autoPauseMinutes: Int
        get() = prefs.getInt("auto_pause_minutes", 0).takeIf { it in AutoPause.OPTIONS } ?: 0
        set(value) = prefs.edit().putInt("auto_pause_minutes", value).apply()

    /** 已經詢問過體能活動權限（自動繼續用），只主動問一次 */
    var askedActivityPermission: Boolean
        get() = prefs.getBoolean("asked_activity_permission", false)
        set(value) = prefs.edit().putBoolean("asked_activity_permission", value).apply()

    /** 第一次開始騎乘或記錄時，已經提醒過關閉電池最佳化 */
    var batteryPromptShown: Boolean
        get() = prefs.getBoolean("battery_prompt_shown", false)
        set(value) = prefs.edit().putBoolean("battery_prompt_shown", value).apply()

    /** 騎乘中與行車提醒時記錄軌跡，存成足跡 */
    var recordJourneys: Boolean
        get() = prefs.getBoolean("record_journeys", true)
        set(value) = prefs.edit().putBoolean("record_journeys", value).apply()

    /** 分享足跡時，自訂地點周圍隱藏的半徑（公尺） */
    var sharePrivacyRadiusM: Int
        get() = prefs.getInt("share_privacy_radius_m", SharePrivacy.DEFAULT_RADIUS_M)
        set(value) = prefs.edit().putInt("share_privacy_radius_m", value).apply()

    /** 分享足跡時不當隱私區的自訂地點 id */
    var sharePrivacyExcluded: Set<String>
        get() = prefs.getStringSet("share_privacy_excluded", emptySet()).orEmpty()
        set(value) = prefs.edit().putStringSet("share_privacy_excluded", value).apply()

    /** 騎乘中與行車提醒用語音播報測速照相與前方降雨 */
    var voiceAlerts: Boolean
        get() = prefs.getBoolean("voice_alerts", true)
        set(value) = prefs.edit().putBoolean("voice_alerts", value).apply()

    /** 在台灣使用中央氣象署的觀測與預報 */
    var useCwa: Boolean
        get() = prefs.getBoolean("use_cwa", true)
        set(value) = prefs.edit().putBoolean("use_cwa", value).apply()

    var askedNotificationPermission: Boolean
        get() = prefs.getBoolean("asked_notification_permission", false)
        set(value) = prefs.edit().putBoolean("asked_notification_permission", value).apply()

    /** 用過出門頁的語音輸入；用過就不再顯示搜尋框下的提示 */
    /** 已下載的離線語音辨識語言代碼（例如 zh-TW）；null＝沒有，語音輸入上網辨識 */
    var offlineVoiceLanguage: String?
        get() = prefs.getString("offline_voice_language", null)
        set(value) = prefs.edit().putString("offline_voice_language", value).apply()

    var usedVoiceRoute: Boolean
        get() = prefs.getBoolean("used_voice_route", false)
        set(value) = prefs.edit().putBoolean("used_voice_route", value).apply()

    // ---- 通知去重 ----

    fun lastRainNotifiedAt(cityId: String): Long = prefs.getLong("last_rain_notified_at_$cityId", 0)

    fun setLastRainNotifiedAt(cityId: String, value: Long) =
        prefs.edit().putLong("last_rain_notified_at_$cityId", value).apply()

    var lastMorningDate: String?
        get() = prefs.getString("last_morning_date", null)
        set(value) = prefs.edit().putString("last_morning_date", value).apply()

    /** 已經通知過的常用路線出發，格式為「路線 id|出發時間」 */
    var notifiedRouteReminders: Set<String>
        get() = prefs.getStringSet("notified_route_reminders", emptySet()).orEmpty()
        set(value) = prefs.edit().putStringSet("notified_route_reminders", value).apply()

    var notifiedWarnings: Set<String>
        get() = prefs.getStringSet("notified_warnings", emptySet()).orEmpty()
        set(value) = prefs.edit().putStringSet("notified_warnings", value).apply()
}
