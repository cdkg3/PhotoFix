package com.example.photofix

import android.content.Context
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class Place(val name: String, val lat: Double, val lng: Double)

object PlaceResolver {

    private var cached: List<Place>? = null

    /**
     * 从 assets/cities.csv 加载离线地名坐标表。
     * 只到城市级，精度几十公里，完全离线不联网。
     */
    fun load(context: Context): List<Place> {
        cached?.let { return it }
        val list = mutableListOf<Place>()
        try {
            context.assets.open("cities.csv").bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val cols = line.split(",")
                    if (cols.size >= 3) {
                        val lat = cols[1].toDoubleOrNull()
                        val lng = cols[2].toDoubleOrNull()
                        if (lat != null && lng != null) {
                            list.add(Place(cols[0].trim(), lat, lng))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // 文件缺失时返回空表，上层会退化成"无地点"
        }
        cached = list
        return list
    }

    /** 找最近的地点；距离超过 80 公里的结果不可信，直接返回 null */
    fun nearest(lat: Double, lng: Double, places: List<Place>): Place? {
        val best = places.minByOrNull { haversine(lat, lng, it.lat, it.lng) } ?: return null
        return if (haversine(lat, lng, best.lat, best.lng) <= 80.0) best else null
    }

    /** 球面大圆距离，单位公里 */
    private fun haversine(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val radius = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLng / 2) * sin(dLng / 2)
        return 2 * radius * atan2(sqrt(a), sqrt(1 - a))
    }
}
