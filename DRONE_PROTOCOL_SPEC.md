# Kompletní komunikační mapa a vývojářská specifikace dronu (CooingDV GL / `1F1F`)

**Zdrojový PCAP:** `/storage/emulated/0/AppProjects/PCAPdroid_30_lis_13_12_55.pcap` (83,76 s, 2 316 paketů, RAW IPv4 `LinkType=101`)
**Identifikovaná platforma:** CooingDV **GL (Extended / Optical-Flow, 21B rámec)**, Capability ID `0x65` (`101`), podpis desky `"1F1F"`
**Cílový stack vlastní aplikace:** Android (Kotlin + Jetpack Compose + Coroutines + Nativní RFC 2435 RTP/MJPEG klient + OpenCV + MediaCodec + Gamepad HID)

---

## 1. Síťová topologie, IP adresy a porty

Dron po zapnutí vytváří otevřený (nebo WPA2) Wi-Fi Access Point s vlastním DHCP serverem a vystupuje jako brána `192.168.1.1`. Nemá přístup k internetu.

| Uzly a parametry sítě | Hodnota | Poznámka pro vývoj Android aplikace |
|---|---|---|
| **IP adresa dronu (AP / Gateway)** | `192.168.1.1` | Pevná adresa pro řízení, telemetrii i RTSP video |
| **Maska podsítě Wi-Fi dronu** | `255.255.255.0` (`/24`) | Telefon dostane z DHCP dronu typicky `192.168.1.2`–`192.168.1.100` *(v PCAPu `10.215.173.1` kvůli lokálnímu VPN tunelu PCAPdroidu)* |
| **Řídicí a telemetrický port** | **UDP `7099`** | Obousměrný kanál na **jednom společném `DatagramSocket`** (efemérní lokální port, v PCAPu `44213`) |
| **RTSP řídicí port videa** | **TCP `7070`** | URL: `rtsp://192.168.1.1:7070/webcam` (stopa `rtsp://192.168.1.1:7070/webcam/track0`) |
| **RTP video stream (data)** | **UDP `client_port` (sudý)** | Vyjednaný v RTSP `SETUP` (v PCAPu `9450` ← `53796` pro přední kameru, `9126` ← `52612` pro spodní kameru) |
| **RTCP řízení toku videa** | **UDP `client_port + 1` (lichý)** | Vyjednaný v RTSP `SETUP` (v PCAPu `9451` ↔ `53797`, resp. `9127` ↔ `52613`) |
| **Vedlejší SD/galerie (pokud osazena)** | HTTP `:80`, FTP `:21` | `http://192.168.1.1/PHOTO/`, `http://192.168.1.1/DCIM/`, FTP `ftp:ftp` kořen `/0/` (pro let se nepoužívá) |

### Odstraněný balast původní aplikace (potvrzeno z DNS v PCAPu)
Původní aplikace se i během letu bez internetu neustále pokoušela kontaktovat 11 reklamních a telemetrických domén (`api16-access-ttp*.tiktokpangle*.us`, `lf-static.tiktokpangle-cdn-us.com`, `adgotest.cn-guangzhou.log.aliyuncs.com`, `unad.oss-accelerate.aliyuncs.com`, `googleads.g.doubleclick.net`, `fundingchoicesmessages.google.com`, `logs.ads.vungle.com`, `web.facebook.com`). Vlastní aplikace poběží **100% offline na lokální Wi-Fi bez jediného oprávnění ke cloudu/reklamám**.

---

## 2. Řídicí a telemetrický protokol (UDP port `7099`)

Veškerá komunikace na portu `7099` probíhá přes **jediný lokální UDP socket** (`DatagramSocket()`). Dron posílá telemetrii zpět na ten zdrojový port telefonu, ze kterého mu chodí heartbeat `01 01`.

### 2.1 Diskrétní příkazy (`APP -> DRONE`, mimo 21B letový rámec)

| Příkaz | Délka | Čistý HEX | Kdy a jak odesílat | Ověřeno v PCAPu |
|---|---:|---|---|---|
| **Heartbeat (Keepalive)** | 2 B | `01 01` | Pravidelně **1× za sekundu (`1 Hz` / `1000 ms`)** po celou dobu připojení (už před startem řízení). Probouzí telemetrii dronu. | **ANO** (`75×`, `5.642s`–`79.678s`, přesně po `1,000 s`) |
| **Přední kamera (720p)** | 2 B | `06 01` | Jednorázově při přepnutí na hlavní přední kameru (následuje auto-reconnect RTSP). | Křížově ověřeno z dekompilace CooingDV |
| **Spodní kamera (480p)** | 2 B | `06 02` | Jednorázově při přepnutí na spodní optical-flow kameru (následuje auto-reconnect RTSP). | **ANO** (`1×` v `53.470s`, o `48 ms` později dron uzavřel RTSP stream a přepnul senzor) |
| **Ukončení řízení** | 2 B | `08 01` | Jednorázově při ukončení `20 Hz` řídicí smyčky / zavření obrazovky letu. **Nikdy neposílat při startu!** | Křížově ověřeno z `FlyController.stop()` |
| **Sync potvrzení Foto** | 2 B | `09 01` | Odpověď aplikace, pokud v telemetrii přijde `rx[2] == 0x4D` (`'M'`, tlačítko foto na RC). | Křížově ověřeno |
| **Sync potvrzení Video** | 2 B | `09 02` | Odpověď aplikace, pokud v telemetrii přijde `rx[2] == 0x58` (`'X'`, tlačítko video na RC). | Křížově ověřeno |
| **Změna Wi-Fi hesla** | 9 B | `0A d0 d1 d2 d3 d4 d5 d6 d7` | Volitelné (pouze u vybraných ID): 8 číslic hesla jako bajty `0x00..0x09`. | Nepoužívat bez vyžádání |

---

### 2.2 Hlavní letový paket GL (`APP -> DRONE`, 21 bajtů, `20 Hz`)

Jakmile uživatel vstoupí do režimu řízení, aplikace odesílá **každých `50 ms` (`20 Hz`)** pevný 21bajtový rámec (v PCAPu zachyceno **1 189 paketů**, medián intervalu `50,32 ms`).
Bajt `B0 = 0x03` je hlavička Wi-Fi-to-UART mostu na čipu kamery; zbylých 20 bajtů (`B1..B20`, délka `0x14 = 20`) putuje po sériové lince přímo do letového kontroléru (FC).

```text
Index:  00  01  02   03    04     05     06     07      08    09..18 (10 bajtů)          19    20
Název: [PF][ST][LN] [ROL] [PIT]  [THR]  [YAW] [FLG1]  [FLG2] [RESERVED PADDING]         [XOR] [END]
Klid:   03  66  14   80    80     80     80     00      02    00 00 00 00 00 00 00 00 00 00  02   99
```

#### Detailní mapa všech 21 bajtů

| Index | Název pole | Rozsah / Hodnota | Střed / Výchozí | Význam a přesná pravidla |
|---:|---|---|---|---|
| `0` | `PREFIX` | `0x03` | `0x03` | Pevný prefix Wi-Fi → UART přemostění |
| `1` | `START` | `0x66` | `0x66` | Pevný startovní bajt letového rámce |
| `2` | `LENGTH` | `0x14` (`20`) | `0x14` | Délka vnitřního rámce (`B1..B20` = 20 bajtů, identifikátor GL rozšířeného protokolu) |
| `3` | **`ROLL`** (`B1`) | `0x01`–`0xFF` (`1`–`255`) | `0x80` (`128`) | Náklon do stran (křidélka): `< 0x80` = **doleva**, `> 0x80` = **doprava**. Přičítá se sem `rollTrim`. *(V PCAPu: `0x7F..0x85`)* |
| `4` | **`PITCH`** (`B2`) | `0x01`–`0xFF` (`1`–`255`) | `0x80` (`128`) | Náklon vpřed/vzad (výškovka): `> 0x80` = **vpřed**, `< 0x80` = **vzad**. Přičítá se sem `pitchTrim`. *(V PCAPu: `0x5F..0xA8`)* |
| `5` | **`THROTTLE`** (`ACC`) | `0x00`–`0xFF` (`0`–`255`) | `0x80` (`128`) | Plyn (stoupání/klesání): `> 0x80` = **nahoru**, `< 0x80` = **dolů**. **Specifikum firmwaru:** pokud po omezení na `1..255` vyjde hodnota `1`, přepíše se na `0x00`. *(V PCAPu: `0x7A..0xFF`)* |
| `6` | **`YAW`** (`TURN`) | `0x01`–`0xFF` (`1`–`255`) | `0x80` (`128`) | Otáčení kolem svislé osy: `< 0x80` = **doleva (CCW)**, `> 0x80` = **doprava (CW)**. Přičítá se sem `yawTrim`. *(V PCAPu: `0x80..0xA0`)* |
| `7` | **`FLAGS1`** | Bitová maska `0x00`–`0x7F` | `0x00` | Jednorázové akční příkazy a spouštěče (viz tabulka bitů níže) |
| `8` | **`FLAGS2`** | Bitová maska `0x00`–`0x03` | `0x02` | Trvalé letové režimy (`0x02` = držení výšky zapnuto, `0x01` = Headless zapnuto) |
| `9..18` | `RESERVED` | `10 × 0x00` | `0x00` | Rezervované nulové bajty (`00 00 00 00 00 00 00 00 00 00`) |
| `19` | **`CHECKSUM`** | `0x00`–`0xFF` | `0x02` (v klidu) | **XOR kontrolní součet:** `B3 ^ B4 ^ B5 ^ B6 ^ B7 ^ B8` *(ekvivalentně `XOR(B3..B18)` — ověřeno na 1 189 / 1 189 paketech v PCAPu bez jediné odchylky!)* |
| `20` | `END` | `0x99` | `0x99` | Pevný ukončovací bajt letového rámce |

---

### 2.3 Bitová mapa příznaků `B7` (`FLAGS1`) a `B8` (`FLAGS2`)

> **Důležité zjištění z PCAPu:** Některé neoficiální návody na internetu mylně uvádějí kalibraci jako hodnotu `0x03`. Tvůj PCAP (v čase `64.208s`–`66.171s`, 40 paketů = `2,0 s`) i dekompilovaný `FlyController` jednoznačně prokázaly, že `B7` je **čistá bitová maska** a kalibrace gyroskopu je bit `0x04`!

#### Bajt `B7` — `FLAGS1` (akční bity)
| Bit | HEX hodnota | Interní symbol CooingDV | Funkce | Doporučená doba držení ve `20 Hz` smyčce |
|---:|---|---|---|---|
| — | `0x00` | — | Normální let / žádná speciální akce | Trvale mimo akce |
| Bit 0 | **`0x01`** | `isFastFly \|\| isFastDrop` | **Automatický Vzlet / Přistání** (One-Key Takeoff / Land toggle) | Pulz `1,0 s` (`20` paketů) |
| Bit 1 | **`0x02`** | `isEmergencyStop` | **Nouzové vypnutí motorů (KILL SWITCH)** — okamžitě zastaví vrtule | Pulz `0,75–1,0 s` (`15–20` paketů pro jistotu doručení přes UDP) |
| Bit 2 | **`0x04`** | `isGyroCorrection` | **Kalibrace gyroskopu** (dron na rovné zemi, zabliká LED) | Pulz **`2,0 s` (`40` paketů)** — *přesně takto zachyceno v PCAPu!* |
| Bit 3 | **`0x08`** | `isCircleTurnEnd` | **360° přemet (Flip)** — aktivuje režim přemetu, směr určí následná výchylka Roll/Pitch | Pulz `0,5–1,0 s` (`10–20` paketů) |
| Bit 4 | **`0x10`** | `isOpenLight` | **Přepnutí LED světel** (pokud je osazeno na FC desce) | Pulz `0,5 s` (`10` paketů) |
| Bit 6 | **`0x40`** | `isGestureMode` | Indikátor režimu gest (zpracovává primárně aplikace přes OpenCV) | Nepoužívat, nahradíme vlastním AI/OpenCV |

#### Bajt `B8` — `FLAGS2` (stavové přepínače letového režimu)
| Bit | HEX hodnota | Interní symbol CooingDV | Funkce | Chování |
|---:|---|---|---|---|
| Bit 0 | **`0x01`** | `isNoHeadMode` | **Headless mód** (řízení relativně k orientaci při startu) | Trvalý přepínač (`0` = vypnuto, `1` = zapnuto) |
| Bit 1 | **`0x02`** | `isFixedHeightMode` | **Držení výšky (Altitude Hold)** | **Výchozí zapnuto (`0x02`)** ve všech paketech v PCAPu. Při kombinaci s Headless módem má `B8` hodnotu `0x03` (`0x02 \| 0x01`). |

---

### 2.4 Ověřené referenční HEX vektory (pro Unit testy v Kotlinu)

| Stav / Akce | Kompletní 21B HEX paket (`UDP -> 192.168.1.1:7099`) | Výpočet `B19` (XOR) |
|---|---|---|
| **Klid / Hover** (střed pák, Altitude Hold ON) | `03 66 14 80 80 80 80 00 02 00 00 00 00 00 00 00 00 00 00 02 99` | `80^80^80^80^00^02 = 02` |
| **Kalibrace gyroskopu** *(z PCAPu `64.208s`)* | `03 66 14 80 80 80 80 04 02 00 00 00 00 00 00 00 00 00 00 06 99` | `80^80^80^80^04^02 = 06` |
| **Vzlet / Přistání (One-Key)** | `03 66 14 80 80 80 80 01 02 00 00 00 00 00 00 00 00 00 00 03 99` | `80^80^80^80^01^02 = 03` |
| **Nouzové zastavení (Emergency Stop)** | `03 66 14 80 80 80 80 02 02 00 00 00 00 00 00 00 00 00 00 00 99` | `80^80^80^80^02^02 = 00` |
| **360° Flip trigger** | `03 66 14 80 80 80 80 08 02 00 00 00 00 00 00 00 00 00 00 0a 99` | `80^80^80^80^08^02 = 0A` |
| **Headless ON + Altitude Hold ON** | `03 66 14 80 80 80 80 00 03 00 00 00 00 00 00 00 00 00 00 03 99` | `80^80^80^80^00^03 = 03` |
| **Plný plyn + mírný Yaw CW** *(z PCAPu `28.408s`)* | `03 66 14 80 80 ff a0 00 02 00 00 00 00 00 00 00 00 00 00 5d 99` | `80^80^FF^A0^00^02 = 5D` |
| **Pitch vpřed** *(z PCAPu `40.021s`)* | `03 66 14 80 a8 80 80 00 02 00 00 00 00 00 00 00 00 00 00 2a 99` | `80^A8^80^80^00^02 = 2A` |
| **Pitch vzad** *(z PCAPu `36.007s`)* | `03 66 14 85 5f 80 80 00 02 00 00 00 00 00 00 00 00 00 00 d8 99` | `85^5F^80^80^00^02 = D8` |

*(Poznámka pro univerzálnost: Pokud bys někdy k aplikaci připojil starší levný klon bez optického toku, který v telemetrii `rx[0]` vrátí ID mimo rozsah `{82, 85, 90..101, 103}`, používá zkrácený 9bajtový TC rámec `03 66 [Roll] [Pitch] [Thr] [Yaw] [Flags] [XOR] 99`. Můžeme v kódu nechat automatický přepínač GL/TC podle prvního bajtu telemetrie.)*

---

### 2.5 Telemetrie / Zpětná vazba z dronu (`DRONE -> APP`, UDP `7099`)

Dron odpovídá na zdrojový UDP port telefonu **~10× za sekundu** (v PCAPu **757 paketů**, medián intervalu `93,10 ms`, průměr `102,39 ms`) 11bajtovým paketem:

```text
HEX:   65  02  31 46 31 46  00 00 00 00 00
ASCII:  e  \x02  1  F  1  F \0 \0 \0 \0 \0
```

| Index | Hodnota v PCAPu | Význam pole |
|---:|---|---|
| `0` | `0x65` (`101`) | **Capability / Resolution ID**: hodnota `101` leží v tabulce `GL_RESOLUTION_IDS` (`90..101, 103`), čímž dron aplikaci oznamuje: *„Používej 21bajtový GL protokol a zpřístupni přepínání dvou kamer.“* |
| `1` | `0x02` | Stav kamery / modulu (`2` = dual-camera GL modul připraven). |
| `2..5` | `31 46 31 46` | ASCII identifikátor firmwaru `"1F1F"`. **Pozor:** při stisku tlačítka Foto/Video na fyzickém dálkovém ovladači se `rx[2]` krátce změní na `0x4D` (`'M'`, v `rx[3]` je počítadlo fotek — naše appka tím může rovnou vyfotit snímek do telefonu!) nebo `0x58` (`'X'`, v `rx[4]` je počítadlo videí — naše appka tím může spustit/zastavit nahrávání!). |
| `6..10` | `00 00 00 00 00` | Nulový padding (u tohoto modelu bez měření napětí baterie do Wi-Fi modulu — detekci slabé baterie vyřešíme odhadem doby letu + poklesem tahu vůči optickému toku). |

**Využití v naší aplikaci (Link Watchdog):**
Poslední čas přijetí `65 02 ...` slouží jako okamžitý **indikátor živého spojení (Link Quality %)**. Pokud po dobu `> 500 ms` nepřijde žádný paket z portu `7099`, HUD okamžitě zobrazí varování výpadku telemetrie a vypne autonomní OpenCV korekce (aby dron neuletěl se starou výchylkou).

---

## 3. Video kanál: RTSP + RTP/MJPEG (TCP `7070` + UDP)

### 3.1 Přesná sekvence RTSP handshake (vyčteno z TCP streamu `37986` a `51432`)

1. **TCP spojení** na `192.168.1.1:7070` (nastavit connect timeout `1500–2000 ms`, `TCP_NODELAY = true`).
2. **`OPTIONS`**:
   ```http
   OPTIONS rtsp://192.168.1.1:7070/webcam RTSP/1.0
   CSeq: 1
   User-Agent: WolfieDrone/1.0

   ```
   Odpověď: `RTSP/1.0 200 OK`, `Public: DESCRIBE, SETUP, TEARDOWN, PLAY, PAUSE`
3. **`DESCRIBE`**:
   ```http
   DESCRIBE rtsp://192.168.1.1:7070/webcam RTSP/1.0
   Accept: application/sdp
   CSeq: 2
   User-Agent: WolfieDrone/1.0

   ```
   Odpověď vrací `Content-Base: rtsp://192.168.1.1:7070/webcam/` a SDP:
   ```sdp
   v=0
   o=- 1 1 IN IP4 127.0.0.1
   s=Test
   a=type:broadcast
   t=0 0
   c=IN IP4 0.0.0.0
   m=video 0 RTP/AVP 26
   a=control:track0
   ```
   *(`RTP/AVP 26` = standardní **RFC 2435 MJPEG**, vzorkovací hodiny `90 000 Hz`.)*
4. **Otevření dvou lokálních UDP socketů** na sudém a lichém portu (`rtpPort`, `rtcpPort = rtpPort + 1`, např. `9450` a `9451`, `SO_RCVBUF = 512 KB`).
5. **`SETUP`**:
   ```http
   SETUP rtsp://192.168.1.1:7070/webcam/track0 RTSP/1.0
   Transport: RTP/AVP/UDP;unicast;client_port=9450-9451
   CSeq: 3
   User-Agent: WolfieDrone/1.0

   ```
   Odpověď vrací `server_port=53796-53797` a `Session: <30znakového HEX ID>`.
6. **KRITICKÝ KROK Z PCAPu (`4.511s`): UDP Hole-Punch paket!**
   Ihned po přijetí odpovědi na `SETUP` (ještě před nebo souběžně s `PLAY`) odešli:
   - z `rtpSocket` na `192.168.1.1:server_rtp_port` 12 bajtů: `80 00 00 00 00 00 00 00 00 00 00 00`
   - z `rtcpSocket` na `192.168.1.1:server_rtcp_port` 8 bajtů: `80 c9 00 01 00 00 00 00`
7. **`PLAY`**:
   ```http
   PLAY rtsp://192.168.1.1:7070/webcam/ RTSP/1.0
   Range: npt=0.000-
   CSeq: 4
   User-Agent: WolfieDrone/1.0
   Session: <SESSION_ID>

   ```
8. **RTSP Keepalive:** Každých **25 sekund** poslat na otevřeném TCP `7070` spojení `OPTIONS rtsp://192.168.1.1:7070/webcam/ RTSP/1.0` s hlavičkou `Session:` (v PCAPu posláno v `34.559s`, tedy po `30 s`) a každou **1 sekundu** krátký RTCP Receiver Report na `server_rtcp_port`.

---

### 3.2 Naměřené parametry obou kamer (z RTCP Receiver Reportů v PCAPu)

| Kamera | Příkaz aktivace | RTP tok z PCAPu | Bitrate / Rozlišení | SSRC v PCAPu | Ztrátovost UDP v testu |
|---|---|---|---|---|---|
| **Přední hlavní kamera** | `06 01` (výchozí po zapnutí) | **258,3 RTP pkt/s** (`12 063` pkt za `46,71 s`) | ~2,8–3,0 Mbit/s MJPEG (typicky 720p / VGA upscaled, ~20–25 fps) | `0x7B7A7978` | `1,1 %` (jitter 2–10 ms) |
| **Spodní kamera (Optical Flow)** | `06 02` | **88,3 RTP pkt/s** (`1 686` pkt za `19,09 s`) | ~0,9–1,0 Mbit/s MJPEG (480p / QVGA, ~20–25 fps, nízká latence pro OpenCV) | `0x94939291` | `1,7 %` (jitter 4–15 ms) |

---

### 3.3 Co přesně se děje při přepnutí kamery (`06 01` / `06 02`) — lekce z PCAPu (`53.470s`–`56.508s`)

V PCAPu jsme zachytili bug původní aplikace, kterému se v naší aplikaci vyhneme:
1. V `53.470s` aplikace poslala UDP `06 02` na port `7099`.
2. O `48 ms` později (`53.518s`) dron korektně poslal TCP `FIN,ACK` na RTSP spojení `7070`, protože v SoC přestavuje obrazový ISP pipeline na druhý CMOS senzor.
3. Původní aplikace (`Lavf`) zkusila v `54.082s` a `55.201s` otevřít nové TCP spojení s příliš krátkým `1,0 s` timeoutem — dron přitom odpověděl `SYN,ACK` za `1,07–1,20 s`, jenže aplikace mu mezitím poslala `RST` a ztratila zbytečně **3 celé sekundy** černé obrazovky!
4. **Řešení v naší aplikaci:** Po odeslání `06 01` nebo `06 02` na obrazovce plynule podržíme poslední snímek s jemným rozostřením („Přepínám kameru…“), čistě zavřeme starý RTSP socket, počkáme `250 ms` a otevřeme nový RTSP socket s **connect timeoutem `2 500 ms`**. Tím chytíme hned první `SYN,ACK` a zkrátíme přepnutí kamery na polovinu (~1,2 s místo 3,0 s).

---

### 3.4 Nativní RFC 2435 RTP-MJPEG skládač v Kotlinu (nulová latence bez 30MB FFmpeg)

Protože dron posílá čistý **RTP Payload Type 26 (RFC 2435 JPEG)**, nepotřebujeme těžkopádný `ijkplayer` ani `ExoPlayer` s 500ms bufferem!
- Každý UDP paket na `rtpPort` má 12B RTP hlavičku (`Byte 1 & 0x80` = **Marker bit `M`**, který označuje poslední fragment snímku; `Bytes 2..3` = `seq`; `Bytes 4..7` = `timestamp`), za ní 8B JPEG hlavičku (`TypeSpecific`, `FragmentOffset` 24 bitů, `Type`, `Q` faktor kvantizace, `Width * 8`, `Height * 8`) a volitelnou tabulku kvantizace (`Q >= 128`, hlavička `MBZ, Precision, Length`).
- Fragmenty se stejným RTP `timestamp` skládáme přímo do předalokovaného `ByteArrayBuffer` (kontrola spojitosti `seq` – při výpadku 1 UDP paketu poškozený snímek rovnou zahodíme a nečekáme, takže obraz nikdy nezamrzá ani nekostičkuje dlouho).
- Při příchodu paketu s `Marker == 1` máme hotový kompletní JPEG v paměti → `BitmapFactory.decodeByteArray` s `inBitmap` (zero-GC recyklace paměti!) → vykreslení na Compose `Canvas` s latencí **pod 20 ms** a současně předání podvzorkované šedotónové matice do OpenCV vlákna.

---

## 4. Rekonstrukce časové osy tvého záznamu (`PCAPdroid_30_lis_13_12_55.pcap`)

| Čas v záznamu | Událost v zachycené komunikaci | Co se reálně stalo |
|---:|---|---|
| `4.427s` – `4.749s` | TCP `7070` `OPTIONS → DESCRIBE → SETUP (9450-9451) → PLAY` | Start streamu přední kamery (`258 pkt/s`) |
| `5.642s` | První UDP `01 01` na `192.168.1.1:7099` | Spuštění `1 Hz` heartbeatu aplikace |
| `5.761s` | První UDP `65 02 31 46 31 46 00 00 00 00 00` z `7099` | Dron zahájil `10 Hz` telemetrii (detekován režim GL `0x65`) |
| `20.552s` | Start `20 Hz` rámců `03 66 14 80 80 80 80 00 02 ... 02 99` | Otevření obrazovky řízení (páky ve středu) |
| `23.226s` – `24.380s` | `Pitch` nahoru až na `0xA0`, mírný `Roll` `0x82..0x85` | 1. test pravé páky vpřed |
| `27.907s` – `28.408s` | `Throttle` plynule `0x7C → 0xFF`, `Yaw` `0x8E..0xA0` | Test levé páky (plný plyn nahoru + rotace doprava) |
| `32.682s` – `33.334s` | `Pitch` nahoru na `0xA3` | 2. test pravé páky vpřed |
| `35.705s` – `36.057s` | `Pitch` dolů na `0x5F` | Test pravé páky vzad |
| `37.364s` – `37.663s` | `Throttle` nahoru na `0xF2`, `Yaw` `0x8C..0x96` | 2. test levé páky nahoru |
| `39.621s` – `40.071s` | `Pitch` nahoru na `0xA8` | 3. test pravé páky vpřed |
| `53.470s` | UDP `06 02` → `53.518s` RTSP `FIN` → `56.508s` nový `PLAY` | **Přepnutí na spodní kameru** (`88 pkt/s`) |
| `64.208s` – `66.171s` | 40× `03 66 14 80 80 80 80 04 02 ... 06 99` (`2,0 s`) | **Stisk tlačítka Kalibrace gyroskopu (`FLAGS1 = 0x04`)** |
| `80.443s` – `82.770s` | Konec `20 Hz` rámců a uzavření RTSP | Ukončení aplikace / záznamu |

---

## 5. Architektura vlastní Android aplikace a nadstandardní funkce

### 5.1 Kritické pravidlo pro Android 10–15: Binding na Wi-Fi bez internetu
Moderní Android při připojení k Wi-Fi dronu (`192.168.1.1` bez internetu) ponechá mobilní data (LTE/5G) jako výchozí síť procesu. Bez explicitního svázání socketů by pakety na `192.168.1.1` odcházely do mobilního operátora!
V naší aplikaci použijeme `ConnectivityManager.requestNetwork`:
```kotlin
val request = NetworkRequest.Builder()
    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    .build()
// Po onAvailable(network):
connectivityManager.bindProcessToNetwork(network) // + network.bindSocket(udpSocket)
```
Tím bude řídicí linka i RTSP fungovat okamžitě i se zapnutými mobilními daty na pozadí!

---

### 5.2 Co všechno naše aplikace umí navíc oproti univerzální čínské appce

1. **Trvalé digitální trimy s profily (`DataStore` + Auto-Trim)**
   - Univerzální aplikace zapomíná trimy po každém vypnutí a nenabízí jemný krok.
   - Naše aplikace přičítá trvalý offset (`rollTrim`, `pitchTrim`, `yawTrim` v rozsahu `-40..+40`) přímo k `0x80` před odesláním, ukládá je trvale do `Preferences DataStore` (možnost více profilů: *Interiér / Venku / S chrániči vrtulí*) a přidá tlačítko **„Auto-Trim“**, které za 3 sekundy visení pomocí spodní kamery (optického toku) automaticky spočítá a uloží ideální trim!

2. **Plně nastavitelné Expo křivky, plynulé škály výkonu (10–100 %) a Deadzone**
   - Univerzální aplikace jen hrubě ořezává výchylku na 30 / 60 / 100 % (na drátě je rychlost čistě klientské škálování pák!).
   - Zavedeme plynulý posuvník výkonu a **kubickou Expo křivku** `out = (1 - expo) * x + expo * x³`: kolem středu bude dron chirurgicky jemný na milimetry v pokoji, ale při plném dorazu páky dá 100 % výkonu (`0x01..0xFF`) proti větru.
   - Možnost okamžitě přepínat **Mode 1 / Mode 2 / Mode 3 / Mode 4** rozložení pák + plovoucí (floating) joysticky kdekoliv pod palci.

3. **Plná podpora fyzického Gamepadu / RC vysílače (Bluetooth & USB-C OTG)**
   - Přímé čtení `MotionEvent` (`AXIS_X`, `AXIS_Y`, `AXIS_Z`, `AXIS_RZ`, `AXIS_HAT_X/Y`) a `KeyEvent` z Xbox, PlayStation DualSense, 8BitDo nebo Radiomaster ovladače přes USB-C/Bluetooth.
   - Fyzické páčky s pružinkou radikálně zpřesní pilotáž bez zakrývání obrazu prsty, mapování triggerů na kameru, foto/video, přemet a okamžitý Kill-Switch.

4. **OpenCV Computer Vision Autopilot (2 režimy pro obě kamery)**
   - **Spodní kamera (`06 02`) — Optical Flow Position & Heading Hold:**
     Lucas-Kanade optický tok (Shi-Tomasi rohy na polovičním rozlišením pro 60+ FPS na mobilním CPU) měří translační posuv (`dx`, `dy`) i stáčení (`rot`) a přes tlumený **PD regulátor** s omezením autority (±25 jednotek páky) automaticky drží dron přibitý nad jedním bodem na podlaze. Jakmile pilot pohne páčkou, stabilizace se na `0,6 s` odpojí (žádné přetahování s pilotem) a po puštění pák ho okamžitě zabrzdí a zakotví!
   - **Přední kamera (`06 01`) — Target Tracking / Follow-Me & Visual Orbit:**
     Označení objektu nebo postavy prstem na displeji (OpenCV tracker / detekce tváře a postavy) → dron sám otáčí `Yaw` tak, aby držel cíl uprostřed záběru, a podle změny velikosti bounding-boxu udržuje bezpečnou vzdálenost pomocí `Pitch`.
   - **Precision Pad Landing:** Automatické vycentrování nad vytištěný ArUco / kontrastní terč spodní kamerou a plynulé sednutí.

5. **Programovatelné letové manévry a makra (Cinematic Sequencer)**
   - **Soft Landing:** Místo prudkého klesnutí plynulé odečítání `Throttle` s kontrolou optického toku až do dosednutí.
   - **Cinematic Pan / 360° Pomalé Panorama:** Konstantní ultra-jemná rotace `Yaw = 0x88` pro plynulé natáčení videa.
   - **Dronie / Helix / Orbit makra** s okamžitým přerušením jakýmkoliv dotykem páky.

6. **Profesionální HUD + Nativní 60fps DVR Rekordér + Černá skříňka**
   - **HUD ve stylu DJI / Betaflight OSD:** Vektor pohybu (optický tok), reálné hodnoty všech 4 os + trimů, indikátor aktivní kamery, ping/jitter/FPS, počet ztracených RTP paketů, stopky doby letu s nastavitelným alarmem baterie (např. 6:30 min).
   - **Dvojitý záznam videa (`MediaCodec` H.264/HEVC):** Volba mezi *čistým záznamem z kamery* a *záznamem s vypáleným OSD HUDem* + digitální stabilizace obrazu (EIS), zoom a otočení o 180°.
   - **Flight Blackbox (`.jsonl` / `.bin`):** Kompletní záznam všech odeslaných i přijatých paketů s časovými značkami pro ladění a zpětné přehrání letu na mapě optického toku.

7. **Bezpečnostní vrstva (Safety & Failsafe)**
   - Nepřehlédnutelné **EMERGENCY STOP** tlačítko s okamžitou prioritní dávkou `20×` paketu s `FLAGS1 = 0x02` (`03 66 14 80 80 80 80 02 02 ... 00 99`).
   - **Touch-Release & App-Background Guard:** Při minimalizaci aplikace, příchozím hovoru nebo ztrátě multi-touch dotyku se všechny osy v téže milisekundě vrátí na `0x80` (střed/visení).

---

## 6. Referenční Kotlin implementace jádra protokolu (připraveno k vložení do projektu)

```kotlin
// language: Kotlin, file: CooingDvGlProtocol.kt, target: Android API 26+
package cz.wolfie.drone.protocol

object CooingDvGlProtocol {
    const val DRONE_IP = "192.168.1.1"
    const val CONTROL_PORT = 7099
    const val RTSP_URL = "rtsp://192.168.1.1:7070/webcam"

    const val CONTROL_INTERVAL_MS = 50L   // 20 Hz
    const val HEARTBEAT_INTERVAL_MS = 1000L // 1 Hz

    const val AXIS_CENTER = 0x80          // 128

    // FLAGS1 (Byte 7) — akční bity
    const val FLAG1_NONE          = 0x00
    const val FLAG1_TAKEOFF_LAND  = 0x01  // bit 0: One-key vzlet / přistání
    const val FLAG1_EMERGENCY     = 0x02  // bit 1: Okamžité vypnutí motorů
    const val FLAG1_CALIBRATE     = 0x04  // bit 2: Kalibrace gyroskopu (držet 2.0 s = 40 paketů)
    const val FLAG1_FLIP_360      = 0x08  // bit 3: 360° přemet
    const val FLAG1_LIGHT_TOGGLE  = 0x10  // bit 4: Přepnutí LED

    // FLAGS2 (Byte 8) — trvalé režimy
    const val FLAG2_HEADLESS      = 0x01  // bit 0: Headless mód
    const val FLAG2_ALTITUDE_HOLD = 0x02  // bit 1: Držení výšky (výchozí zapnuto)

    // Diskrétní pakety na UDP 7099
    val PKT_HEARTBEAT    = byteArrayOf(0x01, 0x01)
    val PKT_CAMERA_FRONT = byteArrayOf(0x06, 0x01)
    val PKT_CAMERA_BOTTOM = byteArrayOf(0x06, 0x02)
    val PKT_EXIT_CONTROL = byteArrayOf(0x08, 0x01)
    val PKT_ACK_PHOTO    = byteArrayOf(0x09, 0x01)
    val PKT_ACK_VIDEO    = byteArrayOf(0x09, 0x02)

    private fun clampAxis(raw: Int, isThrottle: Boolean = false): Int {
        val clamped = raw.coerceIn(1, 255)
        return if (isThrottle && clamped == 1) 0 else clamped
    }

    /**
     * Sestaví 21bajtový letový rámec CooingDV GL se 100% ověřeným XOR kontrolním součtem.
     */
    fun buildControlFrame(
        roll: Int = AXIS_CENTER,
        pitch: Int = AXIS_CENTER,
        throttle: Int = AXIS_CENTER,
        yaw: Int = AXIS_CENTER,
        rollTrim: Int = 0,
        pitchTrim: Int = 0,
        yawTrim: Int = 0,
        flags1: Int = FLAG1_NONE,
        altitudeHold: Boolean = true,
        headless: Boolean = false
    ): ByteArray {
        val bRoll = clampAxis(roll + rollTrim)
        val bPitch = clampAxis(pitch + pitchTrim)
        val bThr = clampAxis(throttle, isThrottle = true)
        val bYaw = clampAxis(yaw + yawTrim)
        val bFlags1 = flags1 and 0xFF
        val bFlags2 = (if (altitudeHold) FLAG2_ALTITUDE_HOLD else 0) or
                      (if (headless) FLAG2_HEADLESS else 0)

        val checksum = (bRoll xor bPitch xor bThr xor bYaw xor bFlags1 xor bFlags2) and 0xFF

        return ByteArray(21).apply {
            this[0] = 0x03
            this[1] = 0x66
            this[2] = 0x14
            this[3] = bRoll.toByte()
            this[4] = bPitch.toByte()
            this[5] = bThr.toByte()
            this[6] = bYaw.toByte()
            this[7] = bFlags1.toByte()
            this[8] = bFlags2.toByte()
            // [9..18] jsou už z výroby ByteArray(21) inicializované na 0x00
            this[19] = checksum.toByte()
            this[20] = 0x99.toByte()
        }
    }
}
```
