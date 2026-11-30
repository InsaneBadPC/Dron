# Wolfie Drone (`cz.wolfie.drone`)

Nativní nízkolatenční Android ovladač pro dron na platformě **CooingDV GL (`0x65` / `1F1F`)** postavený v **Kotlinu + Jetpack Compose**. Běží 100% offline na lokální Wi-Fi (`192.168.1.1`) bez reklamních a analytických SDK a obsahuje přímý **In-App OTA aktualizační systém** napojený na GitHub Releases.

## Klíčové moduly
- **`protocol/CooingDvGlProtocol.kt`** — 21B GL řídicí rámec (`20 Hz`), ověřený XOR kontrolní součet, bitové masky `FLAGS1`/`FLAGS2`, diskrétní UDP příkazy (`01 01`, `06 01`, `06 02`, `08 01`, `09 01`, `09 02`) a parser `10 Hz` telemetrie.
- **`network/DroneConnectionManager.kt`** — explicitní binding procesu a UDP socketu na Wi-Fi bez internetu (`TRANSPORT_WIFI` bez `NET_CAPABILITY_INTERNET`), sdílený `DatagramSocket` na portu `7099`, izolované vlákno pro `20 Hz` řízení, `500 ms` Link Watchdog, pulzní spouštěče a okamžité nulování os na `0x80` při `ON_PAUSE`.
- **`video/RtspMjpegClient.kt`** — nativní RTSP klient (`TCP 7070`, `TCP_NODELAY`), okamžitý UDP hole-punch po `SETUP`, bezbufferový RFC 2435 RTP-MJPEG skládač (`PT 26`) do `StateFlow<Bitmap?>` a plynulé přepínání přední/spodní kamery (`250 ms` prodleva, `2500 ms` connect timeout).
- **`storage/TrimRepository.kt`** — trvalé uložení trimů (`-40..+40`), Expo křivky, Deadzone, max. výkonu (`10–100 %`) a profilů (*Interiér* / *Venku*) přes `Preferences DataStore`.
- **`control/FlightControlProcessor.kt`** — kubická Expo křivka `out = (1 - expo) * x + expo * x³`, Deadzone a podpora fyzického Bluetooth/USB gamepadu (`MotionEvent` + `KeyEvent`).
- **`vision/OpticalFlowStabilizer.kt`** — čistě Kotlinová stabilizace polohy ze spodní kamery (SAD + subpixelový Lucas-Kanade na `80×60` šedotónové matici, tlumený PD regulátor s limitem `±25` a `600 ms` odpojením při zásahu pilota).
- **`update/AppUpdateManager.kt`** — In-App OTA kontrola, stahování s živým průběhem, SHA-256 ověření a přímá instalace aktualizací z GitHub Releases (funguje i přes paralelní LTE/5G při připojené Wi-Fi dronu).
- **`ui/FlightScreen.kt`**, **`ui/DroneIcons.kt`**, **`ui/SettingsModal.kt`** — Kompletně český letecký kokpit s otevřeným středovým průhledem kamery, precizními dvouokruhovými páčkami, vlastními vektorovými ikonami po stranách a plnohodnotným menu **Nastavení** (živá diagnostika spojení s dronem, režimy *Interiér* / *Venku*, vyvážení a kompletní **Legenda ovládání**).

## Build a testy
```bash
./gradlew testDebugUnitTest assembleDebug
```
Při každém pushi na `main` nebo ručním spuštění GitHub Actions se aplikace automaticky otestuje, očísluje (`1.0.<run_number>`), podepíše konzistentním klíčem z GitHub Secrets a publikuje jako nový GitHub Release s `version.json`.
