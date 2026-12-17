package com.example.opencam

import java.io.ByteArrayOutputStream

/**
 * Membungkus JPEG + MP4 menjadi "Motion Photo" (format Google / Android):
 *  - XMP (APP1) disisipkan ke JPEG
 *  - MP4 ditempel di akhir file
 * Google Foto, Pixel, dan galeri lain yang mendukung format ini akan
 * memutar bagian videonya; yang tidak mendukung tetap menampilkan foto biasa.
 */
object MotionPhoto {

    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)

    fun pack(jpeg: ByteArray, mp4: ByteArray, presentationUs: Long): ByteArray {
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return jpeg

        val xmp = buildXmp(mp4.size, presentationUs).toByteArray(Charsets.UTF_8)
        val segLen = 2 + XMP_HEADER.size + xmp.size
        if (segLen > 0xFFFF) return jpeg

        val out = ByteArrayOutputStream(jpeg.size + mp4.size + xmp.size + 64)
        out.write(jpeg, 0, 2) // SOI

        // Salin segmen APPn di awal (Exif dll.), buang XMP lama kalau ada.
        var pos = 2
        while (pos + 4 <= jpeg.size && (jpeg[pos].toInt() and 0xFF) == 0xFF) {
            val marker = jpeg[pos + 1].toInt() and 0xFF
            if (marker < 0xE0 || marker > 0xEF) break
            val len = ((jpeg[pos + 2].toInt() and 0xFF) shl 8) or (jpeg[pos + 3].toInt() and 0xFF)
            if (len < 2 || pos + 2 + len > jpeg.size) break
            val isXmp = marker == 0xE1 && startsWith(jpeg, pos + 4, XMP_HEADER)
            if (!isXmp) out.write(jpeg, pos, 2 + len)
            pos += 2 + len
        }

        out.write(0xFF)
        out.write(0xE1)
        out.write(segLen shr 8)
        out.write(segLen and 0xFF)
        out.write(XMP_HEADER)
        out.write(xmp)

        out.write(jpeg, pos, jpeg.size - pos)
        out.write(mp4)
        return out.toByteArray()
    }

    private fun startsWith(data: ByteArray, off: Int, prefix: ByteArray): Boolean {
        if (off + prefix.size > data.size) return false
        for (i in prefix.indices) if (data[off + i] != prefix[i]) return false
        return true
    }

    private fun buildXmp(videoLen: Int, presentationUs: Long): String = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="OpenCam">
<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
<rdf:Description rdf:about="" xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" xmlns:Container="http://ns.google.com/photos/1.0/container/" xmlns:Item="http://ns.google.com/photos/1.0/container/item/" GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1" GCamera:MotionPhotoPresentationTimestampUs="$presentationUs" GCamera:MicroVideo="1" GCamera:MicroVideoVersion="1" GCamera:MicroVideoOffset="$videoLen" GCamera:MicroVideoPresentationTimestampUs="$presentationUs">
<Container:Directory>
<rdf:Seq>
<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/></rdf:li>
<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLen" Item:Padding="0"/></rdf:li>
</rdf:Seq>
</Container:Directory>
</rdf:Description>
</rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>"""
}
