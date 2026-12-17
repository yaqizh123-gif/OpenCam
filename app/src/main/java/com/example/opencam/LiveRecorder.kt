package com.example.opencam

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import java.io.File
import java.nio.ByteBuffer

/**
 * Perekam "Live Photo".
 *
 * Selalu menyimpan ~1,5 detik frame terakhir (ring buffer) dari ImageAnalysis.
 * Saat shutter ditekan, [beginPost] mengambil buffer itu + ~1,5 detik frame
 * sesudahnya, lalu meng-encode ke MP4 (H.264). Hasilnya ditempel ke JPEG
 * sebagai Motion Photo (lihat [MotionPhoto]).
 */
class LiveRecorder(private val cacheDir: File) : ImageAnalysis.Analyzer {

    class Frame(val data: ByteArray, val tsUs: Long)
    class Clip(val mp4: ByteArray, val stillOffsetUs: Long)

    private class PostJob(
        val postUs: Long,
        val pre: List<Frame>,
        val onCollected: () -> Unit,
        val onClip: (Clip?) -> Unit
    ) {
        val frames = ArrayList<Frame>()
        var startTs = -1L
    }

    /** Rata-rata kecerahan frame terakhir (0..255), dipakai untuk flash otomatis. */
    @Volatile
    var lastLuma: Int = 128

    private val lock = Any()
    private val ring = ArrayDeque<Frame>()
    private var w = 0
    private var h = 0
    private var rot = 0
    private var counter = 0
    private var post: PostJob? = null

    fun clear() {
        synchronized(lock) { ring.clear() }
    }

    /** @return false bila belum siap / masih ada proses sebelumnya. */
    fun beginPost(postMs: Long, onCollected: () -> Unit, onClip: (Clip?) -> Unit): Boolean {
        return synchronized(lock) {
            if (post != null || w == 0) {
                false
            } else {
                post = PostJob(postMs * 1000L, ArrayList(ring), onCollected, onClip)
                true
            }
        }
    }

    override fun analyze(image: ImageProxy) {
        try {
            lastLuma = meanLuma(image)
            val ow = image.width and 15.inv()
            val oh = image.height and 15.inv()
            val rotation = image.imageInfo.rotationDegrees
            val ts = image.imageInfo.timestamp / 1000L

            var finished: PostJob? = null
            var fw = 0
            var fh = 0
            var fr = 0

            synchronized(lock) {
                if (ow != w || oh != h || rotation != rot) {
                    ring.clear()
                    w = ow; h = oh; rot = rotation; counter = 0
                    val j = post
                    if (j != null) {
                        post = null
                        j.onCollected()
                        j.onClip(null)
                    }
                }
                if (counter++ % 2 == 0) { // ~15 fps
                    val f = Frame(image.toI420(ow, oh), ts)
                    val job = post
                    if (job == null) {
                        ring.addLast(f)
                        while (ring.size > 1 && f.tsUs - ring.first().tsUs > PRE_US) ring.removeFirst()
                    } else {
                        if (job.startTs < 0) job.startTs = ts
                        job.frames.add(f)
                        if (ts - job.startTs >= job.postUs) {
                            post = null
                            finished = job
                            fw = w; fh = h; fr = rot
                        }
                    }
                }
            }

            val job = finished
            if (job != null) {
                job.onCollected()
                Thread { job.onClip(encode(job, fw, fh, fr)) }.start()
            }
        } finally {
            image.close()
        }
    }

    // ---------------------------------------------------------------- encode

    private fun encode(job: PostJob, w: Int, h: Int, rotation: Int): Clip? {
        val all = job.pre + job.frames
        if (all.size < 6 || job.startTs < 0) return null
        val t0 = all.first().tsUs
        val stillOffset = (job.startTs - t0).coerceAtLeast(0L)

        val outFile = File.createTempFile("live", ".mp4", cacheDir)
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, 3_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 15)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer.setOrientationHint(rotation)

            val info = MediaCodec.BufferInfo()
            var track = -1
            var idx = 0
            var inputDone = false
            var outputDone = false
            val deadline = System.currentTimeMillis() + 20_000

            while (!outputDone && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        if (idx < all.size) {
                            val img = codec.getInputImage(ii)
                            if (img == null) {
                                codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                fillImage(img, all[idx].data, w, h)
                                codec.queueInputBuffer(ii, 0, w * h * 3 / 2, all[idx].tsUs - t0, 0)
                                idx++
                            }
                        } else {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    oi >= 0 -> {
                        val buf = codec.getOutputBuffer(oi)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (buf != null && info.size > 0 && muxerStarted) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (!outputDone || !muxerStarted) return null
            muxer.stop()
            muxerStarted = false
            return Clip(outFile.readBytes(), stillOffset)
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            outFile.delete()
        }
    }

    private fun fillImage(img: Image, data: ByteArray, w: Int, h: Int) {
        val p = img.planes
        copyToPlane(p[0].buffer, p[0].rowStride, p[0].pixelStride, data, 0, w, h)
        copyToPlane(p[1].buffer, p[1].rowStride, p[1].pixelStride, data, w * h, w / 2, h / 2)
        copyToPlane(p[2].buffer, p[2].rowStride, p[2].pixelStride, data, w * h + w * h / 4, w / 2, h / 2)
    }

    private fun copyToPlane(
        buf: ByteBuffer, rowStride: Int, pixStride: Int,
        src: ByteArray, srcOff: Int, w: Int, h: Int
    ) {
        var s = srcOff
        for (r in 0 until h) {
            val rowStart = r * rowStride
            if (pixStride == 1) {
                buf.position(rowStart)
                buf.put(src, s, w)
                s += w
            } else {
                for (c in 0 until w) buf.put(rowStart + c * pixStride, src[s++])
            }
        }
    }

    // ------------------------------------------------------------ konversi

    private fun meanLuma(image: ImageProxy): Int {
        val p = image.planes[0]
        val buf = p.buffer
        val rs = p.rowStride
        var sum = 0L
        var n = 0
        var y = 0
        while (y < image.height) {
            var x = 0
            while (x < image.width) {
                val i = y * rs + x
                if (i < buf.limit()) {
                    sum += buf.get(i).toInt() and 0xFF
                    n++
                }
                x += 16
            }
            y += 16
        }
        return if (n == 0) 128 else (sum / n).toInt()
    }

    private fun ImageProxy.toI420(outW: Int, outH: Int): ByteArray {
        val out = ByteArray(outW * outH * 3 / 2)
        val yp = planes[0]
        val up = planes[1]
        val vp = planes[2]
        copyPlane(yp.buffer, yp.rowStride, yp.pixelStride, outW, outH, out, 0)
        copyPlane(up.buffer, up.rowStride, up.pixelStride, outW / 2, outH / 2, out, outW * outH)
        copyPlane(vp.buffer, vp.rowStride, vp.pixelStride, outW / 2, outH / 2, out, outW * outH + outW * outH / 4)
        return out
    }

    private fun copyPlane(
        buf: ByteBuffer, rowStride: Int, pixStride: Int,
        w: Int, h: Int, out: ByteArray, off: Int
    ) {
        var o = off
        val dup = buf.duplicate()
        val row = ByteArray(rowStride)
        for (r in 0 until h) {
            val start = r * rowStride
            if (pixStride == 1) {
                dup.position(start)
                dup.get(out, o, w)
                o += w
            } else {
                val len = minOf(rowStride, dup.limit() - start)
                dup.position(start)
                dup.get(row, 0, len)
                for (c in 0 until w) out[o++] = row[c * pixStride]
            }
        }
    }

    companion object {
        private const val PRE_US = 1_500_000L
    }
}
