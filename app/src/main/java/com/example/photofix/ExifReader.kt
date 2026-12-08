package com.example.photofix

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class PhotoMeta(
    val dateTime: String?,
    val latitude: Double?,
    val longitude: Double?
) {
    /** 从 "2026:12:08 18:30:00" 解析出小时，用于判断清晨/黄昏/夜晚 */
    val hour: Int?
        get() {
            val t = dateTime ?: return null
            return try {
                val sdf = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.getDefault())
                val cal = Calendar.getInstance()
                cal.time = sdf.parse(t) ?: return null
                cal.get(Calendar.HOUR_OF_DAY)
            } catch (e: Exception) {
                null
            }
        }
}

object ExifReader {

    /**
     * 读取照片的拍摄时间和 GPS。
     * 关键点：安卓10(API 29)+ 对 MediaStore 里的照片做位置脱敏，
     * 必须先拿到 ACCESS_MEDIA_LOCATION 权限，再用 setRequireOriginal 取原图 Uri。
     */
    fun read(context: Context, uri: Uri): PhotoMeta {
        val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                MediaStore.setRequireOriginal(uri)
            } catch (e: Exception) {
                uri // 非 MediaStore 的 Uri（如文件选择器）不支持，退回原 Uri
            }
        } else {
            uri
        }

        val exif = try {
            context.contentResolver.openInputStream(targetUri)?.use { ExifInterface(it) }
        } catch (e: Exception) {
            null
        } ?: return PhotoMeta(null, null, null)

        val time = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif.getAttribute(ExifInterface.TAG_DATETIME)

        val lat = toDecimal(
            exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE),
            exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE_REF)
        )
        val lng = toDecimal(
            exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE),
            exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF)
        )
        return PhotoMeta(time, lat, lng)
    }

    /** EXIF 的度分秒是有理数格式 "24/1,28/1,4800/1000"，转成十进制 */
    private fun toDecimal(dms: String?, ref: String?): Double? {
        if (dms == null) return null
        val parts = dms.split(",")
        if (parts.size != 3) return null
        val values = parts.map { part ->
            val fraction = part.split("/")
            if (fraction.size == 2) {
                val numerator = fraction[0].toDoubleOrNull() ?: return null
                val denominator = fraction[1].toDoubleOrNull() ?: return null
                if (denominator == 0.0) return null else numerator / denominator
            } else {
                part.toDoubleOrNull() ?: return null
            }
        }
        val decimal = values[0] + values[1] / 60.0 + values[2] / 3600.0
        return if (ref == "S" || ref == "W") -decimal else decimal
    }
}
