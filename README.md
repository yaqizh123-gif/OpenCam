# OpenCam

Aplikasi kamera Android native (Kotlin + CameraX) dengan tampilan ala kamera iPhone.

## Fitur
Semua fitur dideteksi saat runtime. **Jika HP tidak mendukung, kontrolnya disembunyikan.**

- **Live Photo** (Motion Photo): merekam ±1,5 dtk sebelum dan ±1,5 dtk sesudah jepretan, disimpan sebagai satu file JPEG+MP4 (format Google Motion Photo, bisa diputar di Google Foto dan galeri yang mendukung).
- **Flash menyatu dengan jepretan**: saat ON/Auto-gelap, lampu menyala stabil sebelum, selama, dan sesudah rana (termasuk durasi Live Photo), bukan sekali kilat. Kamera depan memakai layar sebagai lampu.
- **Filter**: Vivid (Warm/Cool), Dramatic (Warm/Cool), Mono, Silvertone, Noir, Vintage, Warm, Cool. Pratinjau langsung dan diterapkan ke hasil foto.
- Zoom 0.5× / 1× / 2× / 5× (hanya yang tersedia), pinch zoom, tap untuk fokus
- Night mode, Portrait (bokeh), HDR (jika ada extension dari vendor)
- Timer 3/10 dtk, kompensasi eksposur, grid, level, aspek 4:3 / 16:9
- Video FHD dengan suara
- Ganti kamera depan/belakang (hanya jika ada keduanya)
- Hasil masuk ke `DCIM/Camera` via MediaStore, dan tombol thumbnail membuka **galeri bawaan merek HP** (Samsung, Xiaomi/Redmi/POCO, OPPO/realme/OnePlus, vivo/iQOO, Huawei/Honor, Pixel, Motorola, Sony, ASUS, Transsion, dll.), jika tidak ada pakai galeri default sistem.

## Build via GitHub
1. Buat repo baru, upload isi folder ini, push ke `main`.
2. Tab **Actions** → *Build APK* berjalan otomatis → unduh artifact **OpenCam-debug-apk**.
3. Untuk rilis: buat tag `v1.0` dan APK terlampir di Releases.

## Build lokal
Buka di Android Studio (Ladybug+), atau `gradle :app:assembleDebug`.
Butuh JDK 17 dan Android SDK 35. minSdk 29 (Android 10).

## Catatan
- Live Photo tidak aktif bersama Night/Portrait/HDR dan otomatis disembunyikan di HP yang tidak bisa menjalankan kombinasi use case-nya.
- Package: `com.example.opencam`, ganti sesuai kebutuhan.
