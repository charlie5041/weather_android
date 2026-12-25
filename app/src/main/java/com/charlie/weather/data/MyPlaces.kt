package com.charlie.weather.data

import java.util.Locale

/**
 * 「我的地點」是城市列表裡有自訂名稱（住家、公司…）的地點；常用路線存檔時則把起終點複製一份存在路線裡。
 * 地點從清單刪掉後路線還留著那份，兩邊就對不起來：設定裡「我的地點」是空的，分享足跡也少了隱私區。
 */
object MyPlaces {
    /** 城市列表裡的「我的地點」 */
    fun saved(cities: List<City>): List<City> = cities.filter { it.label != null && !it.isCurrentLocation }

    /**
     * 常用路線用到、但已經不在「我的地點」的自訂地點（起點、途經點、終點）。
     * 同一個 id、同一個座標或同一個名稱已經在「我的地點」裡的不算（例如搬家後重新加了一個「住家」）。
     */
    fun missingFromRoutes(cities: List<City>, favorites: List<FavoriteRoute>): List<City> {
        val saved = saved(cities)
        val ids = cities.map { it.id }.toSet()
        val keys = saved.map(::key).toSet()
        val labels = saved.mapNotNull { it.label }.toSet()
        return favorites.asSequence()
            .flatMap { sequenceOf(it.from) + it.via.asSequence() + sequenceOf(it.to) }
            .filter { it.label != null && !it.isCurrentLocation }
            .filter { it.id !in ids && key(it) !in keys && it.label !in labels }
            .distinctBy { it.label }
            .toList()
    }

    private fun key(city: City) = "%.4f,%.4f".format(Locale.US, city.latitude, city.longitude)
}
