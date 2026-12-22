# Phone Connect

**by Natanael**

Aplikasi Android berbasis **Kotlin + Jetpack Compose** untuk memantau jarak antar **2 HP** yang sama-sama menjalankan Phone Connect menggunakan sinyal **BLE (Bluetooth Low Energy) RSSI** dalam radius sekitar **10 meter** (dapat diatur 1–15 meter).

## Fitur Utama

- **Identitas & Ikon**: Nama aplikasi **Phone Connect** dengan label **"by Natanael"** dan ikon kursor putih adaptif.
- **Deteksi 2 HP (BLE Advertise + Scan)**: Kedua HP sekaligus menyiarkan dan memindai Service UUID khusus Phone Connect, lengkap dengan ID 8 karakter hex agar tahan terhadap pengacakan alamat MAC Android.
- **Filter Jarak RSSI**: Penghalusan sinyal (penolakan lonjakan + EMA) dan estimasi jarak *log-distance path loss* dengan *hysteresis* agar alarm tidak berkedip-kedip di batas jarak.
- **Kontrol Perangkat & Batas Jarak**:
  - Tambah perangkat otomatis dari daftar *Terdeteksi di Sekitar* atau manual lewat ID 8 karakter.
  - Hapus perangkat dari daftar pantauan.
  - Slider batas jarak (1–15 meter, default **10 m**) + tombol cepat (`5 m`, `10 m`, `15 m`) dan kalibrasi `TxPower @1m`.
- **Foreground Service**: Pemantauan tetap berjalan di latar belakang selama layanan aktif (dengan notifikasi & tombol *Hentikan Radar*).
- **Peringatan Layar Penuh + Suara Keras & Getar**:
  - Tetap berbunyi walau HP dalam mode *Silent* / *Getar* (menggunakan kanal `USAGE_ALARM` / `STREAM_ALARM` + cadangan sirene sintesis).
  - Muncul penuh di atas *lock screen*.
  - Tombol **"Aku tau"**: Menghentikan alarm & getar lalu menutup layar peringatan.
  - Tombol **"Tetap bunyikan"**: Menutup layar peringatan supaya HP bisa dipakai lagi, sementara alarm & getar tetap berbunyi di latar belakang dengan notifikasi tombol **Matikan alarm**.
- **Build APK Otomatis**: Workflow GitHub Actions di `.github/workflows/build-apk.yml`.

## Cara Menggunakan di 2 HP

1. Unduh dan instal APK di **HP A** dan **HP B**.
2. Buka **Phone Connect** di kedua HP dan berikan izin Bluetooth serta Notifikasi.
3. Aktifkan Bluetooth saat diminta sistem, lalu tekan **Mulai Radar** di kedua HP.
4. Pada HP A, lihat daftar **Terdeteksi di Sekitar**, lalu tekan **Tambah** pada HP B (atau gunakan **Tambah Manual** dengan ID 8 karakter yang tampil di pojok kanan atas HP B).
5. Atur **Batas Jarak Alarm** sesuai kebutuhan (default **10 m**).
6. Gunakan tombol **Uji Alarm** untuk mengetes suara keras, getar, layar penuh, serta tombol **"Aku tau"** dan **"Tetap bunyikan"**.

> **Catatan Kalibrasi:** Estimasi jarak dari BLE RSSI dipengaruhi dinding, tas, atau orientasi HP. Letakkan kedua HP berjarak **1 meter**, lihat rata-rata dBm yang tampil, lalu sesuaikan lewat ikon pengaturan di kartu *Batas Jarak Alarm*.

> **Android 14+:** Jika alarm tidak otomatis tampil penuh saat layar terkunci, ketuk banner **Aktifkan Izin Peringatan Layar Penuh** di dalam aplikasi.

## Mengunduh APK dari GitHub Actions

1. Buka tab **Actions** pada repositori ini di GitHub.
2. Pilih run terbaru dari workflow **Build Android APK**.
3. Unduh artifact **`PhoneConnect-debug-apk`** yang berisi file `app-debug.apk`.