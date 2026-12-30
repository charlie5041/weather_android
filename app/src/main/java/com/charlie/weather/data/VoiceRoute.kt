package com.charlie.weather.data

/**
 * 用說的查沿路天氣：把「從住家到台北 101，騎機車」這類句子拆成起點、終點與交通方式。
 * 只用規則，不用 AI，離線也能跑；地名對不上自訂地點時交給地址搜尋。
 */
object VoiceRoute {
    /** 句子拆出來的原始文字（還沒對應到地點） */
    data class Spoken(val from: String?, val to: String?, val mode: TravelMode?)

    /** 對應後的一端 */
    sealed interface Place {
        /** 我的地點、最近用過的地點或常用路線的起終點 */
        data class Known(val city: City) : Place

        /** 目前位置（沒說起點，或說了「這裡」） */
        data object Here : Place

        /** 要用地址搜尋的文字 */
        data class Search(val query: String) : Place
    }

    data class Plan(
        val from: Place,
        val to: Place,
        val mode: TravelMode?,
        val via: List<City> = emptyList(),
        /** 整條對上常用路線時 */
        val favorite: FavoriteRoute? = null,
    )

    // 長的放前面，「騎機車」先於「機車」
    private val modeWords = listOf(
        "騎腳踏車" to TravelMode.BIKE, "騎自行車" to TravelMode.BIKE, "騎單車" to TravelMode.BIKE,
        "腳踏車" to TravelMode.BIKE, "自行車" to TravelMode.BIKE, "單車" to TravelMode.BIKE, "自轉車" to TravelMode.BIKE,
        "騎摩托車" to TravelMode.SCOOTER, "騎機車" to TravelMode.SCOOTER, "摩托車" to TravelMode.SCOOTER,
        "機車" to TravelMode.SCOOTER, "騎車" to TravelMode.SCOOTER,
        "開車" to TravelMode.CAR, "汽車" to TravelMode.CAR,
        "走路" to TravelMode.WALK, "步行" to TravelMode.WALK, "走過去" to TravelMode.WALK,
    )

    private val leadingFillers = listOf("幫我查一下", "幫我查", "我想要", "我要", "我想", "查一下", "請問", "請", "查")
    private val trailingFillers = listOf(
        "的沿路天氣", "沿路天氣", "的天氣", "天氣", "怎麼走", "的路線", "這條路線", "那條路線", "那一條", "這條", "那條",
        "路線", "一下", "好了", "吧",
    )

    private val hereWords = setOf("這裡", "這邊", "我這裡", "目前位置", "現在位置", "現在的位置", "目前的位置", "所在位置")
    private val homeWords = setOf("住家", "家", "家裡", "我家", "回家", "下班")
    private val workWords = setOf("公司", "辦公室", "上班")

    private val digits = mapOf('零' to '0', '〇' to '0', '一' to '1', '二' to '2', '三' to '3', '四' to '4', '五' to '5', '六' to '6', '七' to '7', '八' to '8', '九' to '9')

    /** 去掉空白與標點、臺→台、連續兩個以上的國字數字換成阿拉伯數字（台北一零一 → 台北101） */
    fun normalize(text: String): String {
        val cleaned = text
            .replace('臺', '台')
            .filterNot { it.isWhitespace() || it in "，。、！？,.!?；;：:「」『』\"'→->＞~～" }
            .lowercase()
        return Regex("[零〇一二三四五六七八九]{2,}").replace(cleaned) { m -> m.value.map { digits.getValue(it) }.joinToString("") }
    }

    /** 拆出交通方式後剩下的句子 */
    private fun takeMode(text: String): Pair<String, TravelMode?> {
        for ((word, mode) in modeWords) {
            val i = text.indexOf(word)
            if (i >= 0) {
                var rest = text.removeRange(i, i + word.length)
                // 「用走路」「坐汽車」的連接字一起拿掉
                rest = rest.replace(Regex("(用|坐|搭)$"), "").replace(Regex("^(用|坐|搭)"), "")
                return rest to mode
            }
        }
        return text to null
    }

    private fun stripFillers(text: String): String {
        var t = text
        var changed = true
        while (changed) {
            changed = false
            leadingFillers.firstOrNull { t.startsWith(it) && t.length > it.length }?.let { t = t.removePrefix(it); changed = true }
            trailingFillers.firstOrNull { t.endsWith(it) && t.length > it.length }?.let { t = t.removeSuffix(it); changed = true }
        }
        return t
    }

    /** 句子 → 起點、終點、交通方式的原始文字 */
    fun parse(heard: String): Spoken {
        val (withoutMode, mode) = takeMode(normalize(heard))
        val text = stripFillers(withoutMode.trim())
        if (text.isEmpty()) return Spoken(null, null, mode)
        if (text == "回家") return Spoken(null, "家", mode)
        Regex("^(?:從|由)(.+?)(?:到|去|回|往|至)(.+)$").find(text)?.let { m ->
            return Spoken(m.groupValues[1], m.groupValues[2], mode)
        }
        Regex("^(?:去|到|回|往|前往)(.+)$").find(text)?.let { m -> return Spoken(null, m.groupValues[1], mode) }
        Regex("^(.+?)(?:到|去|回|往)(.+)$").find(text)?.let { m ->
            return Spoken(m.groupValues[1], m.groupValues[2], mode)
        }
        return Spoken(null, text, mode)
    }

    /** 自訂地點名稱的比對鍵：家、回家都算住家，上班算公司 */
    private fun canonical(name: String): String {
        val n = normalize(name)
        return when (n) {
            in homeWords -> "住家"
            in workWords -> "公司"
            else -> n
        }
    }

    /**
     * 把句子對應到地點。順序：整句是常用路線的名稱 → 起終點都對上同一條常用路線 →
     * 我的地點（含自己取的名字） → 常用路線的起終點 → 最近用過的地點 → 地址搜尋。
     */
    fun resolve(heard: String, places: List<City>, favorites: List<FavoriteRoute>, recent: List<City> = emptyList()): Plan? {
        val spoken = parse(heard)
        val (rest, _) = takeMode(normalize(heard))
        val whole = stripFillers(rest)
        // 整句就是常用路線的名稱（例如「上班」「去健身房」這條路線取名「健身房」）
        favorites.firstOrNull { normalize(it.name) == whole || normalize(it.name) == spoken.to && spoken.from == null }?.let { f ->
            return Plan(Place.Known(f.from), Place.Known(f.to), spoken.mode ?: f.mode, f.via, f)
        }
        // 整句是某個我的地點（名字裡剛好有「到」「回」之類的字，例如「回龍」），不要拆
        val saved = MyPlaces.saved(places)
        val wholePlace = saved.firstOrNull { p -> p.label?.let(::normalize) == whole }
        val (fromText, toText) = if (wholePlace != null) null to whole else spoken.from to spoken.to
        if (toText.isNullOrEmpty()) return null

        val routeEnds = favorites.flatMap { listOf(it.from, it.to) + it.via }.filter { it.label != null && !it.isCurrentLocation }
        fun find(text: String): Place {
            if (normalize(text) in hereWords) return Place.Here
            val key = canonical(text)
            val match = saved.firstOrNull { it.label?.let(::canonical) == key }
                ?: routeEnds.firstOrNull { it.label?.let(::canonical) == key }
                ?: recent.firstOrNull { canonical(it.displayName) == key }
            return match?.let { Place.Known(it) } ?: Place.Search(text)
        }

        val from = fromText?.takeIf { it.isNotEmpty() }?.let(::find) ?: Place.Here
        val to = find(toText)
        // 起終點都對上同一條常用路線：沿用它的途經點與交通方式
        if (from is Place.Known && to is Place.Known) {
            favorites.firstOrNull { f -> canonical(f.from.displayName) == canonical(from.city.displayName) && canonical(f.to.displayName) == canonical(to.city.displayName) }
                ?.let { f -> return Plan(Place.Known(f.from), Place.Known(f.to), spoken.mode ?: f.mode, f.via, f) }
        }
        return Plan(from, to, spoken.mode)
    }

    /**
     * 搜尋框打字時先從常用的地點找：我的地點（含住家／公司同義字）→ 常用路線的起終點與途經點 →
     * 地點清單其他城市 → 最近搜尋。先放名稱完全對上的，再放名稱或地址含這幾個字的；同一個位置只列一次。
     */
    fun matchPlaces(query: String, places: List<City>, favorites: List<FavoriteRoute>, recent: List<City> = emptyList()): List<City> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val key = canonical(query)
        val candidates = (MyPlaces.saved(places) +
            favorites.flatMap { listOf(it.from) + it.via + listOf(it.to) }.filter { it.label != null } +
            places.filter { it.label == null } +
            recent).filter { !it.isCurrentLocation }
        fun texts(c: City) = listOfNotNull(c.label, c.displayName, c.name, c.address, c.subtitle).map(::normalize)
        val exact = candidates.filter { c -> c.label?.let(::canonical) == key || canonical(c.displayName) == key }
        val partial = candidates.filter { c -> texts(c).any { it.contains(q) } }
        return (exact + partial)
            .distinctBy { "%.4f,%.4f".format(java.util.Locale.US, it.latitude, it.longitude) }
            .take(8)
    }
}
