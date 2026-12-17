package com.example.opencam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.hypot
import kotlin.math.max

data class CamFilter(
    val id: String,
    val label: String,
    val matrix: ColorMatrix?,
    val vignette: Float = 0f
) {
    val isOriginal: Boolean get() = matrix == null && vignette == 0f
}

object Filters {

    /** Matriks warna: saturasi -> kontras/kecerahan -> tint RGB. */
    private fun cm(
        sat: Float = 1f, contrast: Float = 1f, bright: Float = 0f,
        r: Float = 1f, g: Float = 1f, b: Float = 1f
    ): ColorMatrix {
        val m = ColorMatrix()
        m.setSaturation(sat)
        val t = (-0.5f * contrast + 0.5f) * 255f + bright
        val c = ColorMatrix(
            floatArrayOf(
                contrast * r, 0f, 0f, 0f, t,
                0f, contrast * g, 0f, 0f, t,
                0f, 0f, contrast * b, 0f, t,
                0f, 0f, 0f, 1f, 0f
            )
        )
        m.postConcat(c)
        return m
    }

    val all: List<CamFilter> = listOf(
        CamFilter("original", "Original", null),
        CamFilter("vivid", "Vivid", cm(sat = 1.35f, contrast = 1.1f)),
        CamFilter("vivid_warm", "Vivid Warm", cm(1.2f, 1.05f, 6f, r = 1.06f, b = 0.94f)),
        CamFilter("vivid_cool", "Vivid Cool", cm(1.2f, 1.05f, 0f, r = 0.95f, b = 1.07f)),
        CamFilter("dramatic", "Dramatic", cm(0.75f, 1.35f, -12f), vignette = 0.55f),
        CamFilter("dramatic_warm", "Dramatic Warm", cm(0.8f, 1.3f, -8f, r = 1.08f, b = 0.9f), vignette = 0.5f),
        CamFilter("dramatic_cool", "Dramatic Cool", cm(0.8f, 1.3f, -8f, r = 0.92f, b = 1.1f), vignette = 0.5f),
        CamFilter("mono", "Mono", cm(sat = 0f, contrast = 1.05f)),
        CamFilter("silvertone", "Silvertone", cm(sat = 0f, contrast = 1.15f, bright = 10f)),
        CamFilter("noir", "Noir", cm(sat = 0f, contrast = 1.6f, bright = -25f), vignette = 0.6f),
        CamFilter("vintage", "Vintage", cm(0.7f, 0.85f, 22f, r = 1.05f, b = 0.9f), vignette = 0.25f),
        CamFilter("warm", "Warm", cm(1.1f, 1.02f, 4f, r = 1.07f, b = 0.92f)),
        CamFilter("cool", "Cool", cm(1.05f, 1.02f, 0f, r = 0.93f, b = 1.08f))
    )

    /** Paint untuk layer pratinjau (null = tanpa filter). */
    fun previewPaint(f: CamFilter): Paint? =
        f.matrix?.let { Paint().apply { colorFilter = ColorMatrixColorFilter(it) } }

    /** Terapkan filter ke bitmap (termasuk vinyet bila ada). */
    fun apply(src: Bitmap, f: CamFilter): Bitmap {
        if (f.isOriginal) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        f.matrix?.let { p.colorFilter = ColorMatrixColorFilter(it) }
        c.drawBitmap(src, 0f, 0f, p)
        if (f.vignette > 0f) {
            val cx = out.width / 2f
            val cy = out.height / 2f
            val vp = Paint()
            vp.shader = RadialGradient(
                cx, cy, hypot(cx, cy),
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((255 * f.vignette).toInt(), 0, 0, 0)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), vp)
        }
        return out
    }

    /**
     * Terapkan filter ke JPEG. Hasil sudah ditegakkan sesuai orientasi EXIF
     * (jadi tidak perlu tag orientasi lagi). Sisi terpanjang dibatasi ~4096px
     * supaya tidak kehabisan memori di HP RAM kecil.
     */
    fun applyToJpeg(jpeg: ByteArray, f: CamFilter): ByteArray? {
        if (f.isOriginal) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        val longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / sample > 4096) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return null

        val orientation = try {
            ExifInterface(ByteArrayInputStream(jpeg))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(-90f); m.postScale(-1f, 1f) }
        }
        val upright = if (m.isIdentity) decoded
        else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        if (upright !== decoded) decoded.recycle()

        val filtered = apply(upright, f)
        if (filtered !== upright) upright.recycle()

        val out = ByteArrayOutputStream()
        filtered.compress(Bitmap.CompressFormat.JPEG, 95, out)
        filtered.recycle()
        return out.toByteArray()
    }
}
