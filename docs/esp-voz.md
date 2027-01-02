# StickS3 como micro/altavoz remoto de Clawcharm

Flujo objetivo: **Servidor (OpenClaw) → App → ESP**. La app sigue llevando la llamada;
el ESP solo pone el micro y el altavoz. Rama `feat/esp-voz` (hitos 1-2) y `feat/esp-voz-315` (hito 3, sobre 3.15.1). Estado: hito 1 escrito, hito 2 (eco BLE) medido con el móvil (97 kb/s dúplex, ida y vuelta media 58 ms, p95 102 ms, 0 pérdidas), hito 3 (voz completa y Pet) compilado y probado en el ordenador **sin probar con la placa**. Transporte decidido por Dani: **BLE**, detrás de una interfaz (`EspLink`).

> Nota: en este repo (3.9.6, paquete `app.clawcharm`) **no existen `Voice.kt` ni `Audio.kt`**.
> El equivalente está en `app/src/main/java/app/clawcharm/calls/`. Rutas abajo relativas a ahí.

> **Actual (firmware 3.15.1-2):** llamada de placa aislada y PTT con B. Véase §9; las secciones anteriores describen los hitos históricos.

## 1. Dónde enchufar fuente y destino

La llamada ya está aislada detrás de un puerto: `CallSound` (`ports/Sounding.kt:9-21`).
Todo lo que toca micro y altavoz pasa por él, y `CallEngine` no sabe nada de Android.

| Qué | Puerto | Implementación actual | Hueco para el ESP |
|---|---|---|---|
| **Fuente** (micro) | `CallSound.mic(each, broken)` `Sounding.kt:12`, `OpenMic` `:22` | `AndroidCallSound.kt:26` → `Mic.kt:15-35`. Entrega `ShortArray(320)` a 16 kHz cada 20 ms con `each(f)` en `Mic.kt:32` | Un `OpenMic` que reciba tramas del ESP y llame a `each` con 320 muestras (= `MicFormat`, `UlawDown.kt:24-28`). Lo consume `CallEngine.openMic/frame` `CallEngine.kt:141-160` |
| **Destino** (altavoz, voz en crudo) | `CallSound.line(rate, started, written, drained)` `Sounding.kt:18`, `VoiceLine` `:30` | `AndroidCallSound.kt:28` → `Speaker.kt:16-54` (`AudioTrack`, cola en `:31`, `hold` `:32`, `kill` `:33`, `aheadMs` `:30`) | Un `VoiceLine` que remuestree el PCM (`rate` suele ser 24000, `SoundFormat.kt:13`) y lo envíe al ESP respetando `hold/kill` (cortar al momento) y los tres callbacks. Se crea en `Answer.kt:162` |
| **Destino** (voz como archivo) | `CallSound.file(...)` `Sounding.kt:20` | `AndroidCallSound.kt:43-64` (`MediaPlayer`) | El ESP no decodifica mp3/ogg: decodificar en el móvil (`MediaCodec`) a PCM y reutilizar la `VoiceLine`. Se llama en `Answer.kt:167` |
| Permiso / disponibilidad | `micAllowed` `Sounding.kt:10` | `AndroidCallSound.kt:25` (usado en `CallEngine.kt:190`) | «ESP conectado» en vez de `RECORD_AUDIO` |
| Ruta de salida | `SoundRoute`/`Exit` `Sounding.kt:6,23` | `Route.kt:16-67` (modo `IN_COMMUNICATION`, auriculares, proximidad) | Añadir `Exit.ESP` o una ruta nula; el ESP no pasa por el sistema |
| Cableado | — | `Wiring.kt:109`: `AndroidCallSound(app, callSettings)` | Un `CallSound` decorador que reparta entre móvil y ESP según ajuste (`domain/CallSettings.kt`) |

Lo que **no** cambia: `take/leave` (foco de audio, `AndroidCallSound.kt:32-41`) se queda en el móvil;
`AndroidPhoneEars` (`piped`, 16 kHz) y `OpenClawEars` (μ-law 8 kHz vía `UlawDown`) no se tocan.
`UlawDown` (16 kHz→8 kHz μ-law) y `SoundFormat.wide` (`SoundFormat.kt:16`, μ-law→PCM, ahora `private`)
sirven de códec base para el enlace con el ESP.

Manifiesto (`AndroidManifest.xml:3-17`; permisos y servicio añadidos en el hito 2, §4): faltaban `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` (API 31+),
`BLUETOOTH`/`BLUETOOTH_ADMIN` `maxSdkVersion=30` (minSdk es 29, `app/build.gradle.kts:8`) y un
servicio en primer plano de tipo `connectedDevice`.

### Problema de eco (vale para BLE y Wi-Fi)
`Mic.kt:22-25` usa `VOICE_COMMUNICATION` + `AcousticEchoCanceler`: cancela el altavoz **del móvil**.
El ESP tiene micro y altavoz a pocos cm y ese AEC no lo ve. Opciones: (a) semidúplex: callar el micro
del ESP mientras suena (el motor ya tiene `talking`/`NearGate`, y se pierde interrumpir hablando);
(b) AEC en el ESP (esp-sr/AFE, apenas viable con Arduino/M5Unified; requiere ESP-IDF).

## 2. BLE (GATT propio) frente a Wi-Fi local

Aclaración: la StickS3 (ESP32-S3) **no tiene Bluetooth clásico**, así que quedan fuera HFP/A2DP
(que Android enrutaría solo: `Route.kt:65` ya reconoce `BLUETOOTH_SCO`). Tampoco LE Audio isócrono en S3.
Pero **sí tiene Wi-Fi 2,4 GHz**, por eso la comparación es real.

| | BLE, GATT propio + audio comprimido | Wi-Fi local (WebSocket/UDP) |
|---|---|---|
| Ancho de banda | PCM 16 kHz = 256 kb/s: demasiado. Hace falta μ-law 8 kHz (64 kb/s, ya existe en app) o ADPCM 4 bit 16 kHz (64 kb/s); Opus/LC3 ≈ 16-24 kb/s pero pesa en el S3 | Sobra: PCM crudo o cualquier códec |
| Latencia | +30-100 ms con intervalos 7,5-15 ms y buffer de jitter | Menor y estable en buena red; picos por ahorro de energía del AP |
| Batería (250 mAh aprox.) | Muy buena: horas con radio activa baja | Mala: ~100 mA+ continuos, del orden de 2 h |
| Puesta en marcha | Emparejar con passkey (la pantalla del ESP puede mostrarlo) y bonding; sin credenciales Wi-Fi | Hay que meter SSID/clave en el ESP (NVS, aprovisionamiento por BLE o SoftAP) y descubrirlo (mDNS) |
| Alcance | ~10 m línea de vista, el móvil tiene que estar cerca | Toda la casa, mismo LAN; fuera de casa no funciona sin hotspot |
| Android | Servicio en primer plano + permisos BT; MTU 185-247, `writeWithoutResponse` hacia la app y notificaciones hacia el ESP; fragmentación y reconexión propias | Sin permisos especiales hasta API 36 (permiso de red local); AP con aislamiento de clientes o red de invitados lo rompe |
| Seguridad | LE Secure Connections; superficie pequeña | TLS en el ESP es caro (cert. pinning); sin TLS, audio en claro en la LAN |
| Riesgo principal | Caudal irregular (cortes), codecs propios a mantener, Android mata conexiones en segundo plano según fabricante | Consumo, provisioning, redes domésticas variopintas |

Recomendación (sin decidir): para un accesorio de bolsillo a pilas, BLE con μ-law 8 kHz reutilizando
`UlawDown` es lo más barato de probar; dejar la `VoiceLine`/`OpenMic` detrás de una interfaz de
transporte para poder cambiar a Wi-Fi sin tocar el motor. Medir antes el caudal real del par
StickS3 + móvil concreto.

### Hitos propuestos
1. Grabar N s y reproducir en el ESP: valida micro, altavoz, ganancias.
2. **(este, escrito; ver §4)** GATT mínimo: eco (el ESP reenvía lo que le mandan) + medir caudal, pérdida y latencia.
3. `EspCallSound` en la app (`mic` + `line`), semidúplex.
4. Emparejado/bonding, reconexión, botón del ESP como mute/colgar.

## 3. Firmware (hito 1)
`esp/` — PlatformIO + Arduino + M5Unified. `src/main.cpp`: botón A (o `r` por serie) → graba 4 s a
16 kHz mono 16 bit en PSRAM (tramas de 320 = las de la app) → reproduce. Micro y altavoz no pueden
estar activos a la vez (ejemplo oficial de M5Unified), por eso `end()`/`begin()` alternos.
Build: `cd esp && pio run`; flasheo (no hecho): `pio run -t upload`.

## 4. Hito 2: eco BLE (medir caudal y latencia)

### Piezas
| | Dónde |
|---|---|
| Firmware: servidor GATT (NimBLE de Arduino-ESP32 4.0, API `BLE.h`) | `esp/src/echo.cpp`, formato en `esp/src/frame.h`; `main.cpp` lo arranca y pinta el estado |
| Prueba de `frame.h` en el ordenador | `esp/host/frame_test.cpp` |
| App: formato, medidor, informe (puro, con tests) | `app/.../esp/domain/EchoFrame.kt`, `EchoMeter.kt`; test `EchoMeterTest.kt` |
| App: interfaz de transporte | `esp/ports/EspLink.kt` (`send`, `control`, `listener`, estado) |
| App: BLE (escaneo, MTU, suscripciones, cola de escrituras) | `esp/adapters/BleEspLink.kt` |
| App: sesión de prueba y servicio `connectedDevice` | `esp/adapters/EspSession.kt`, `EspService.kt` |
| App: pantalla de prueba | `esp/ui/EspActivity.kt`; fila «Prueba BLE con la placa ESP» en Ajustes → conexión, **solo con `-Psecure=false`** (`BuildConfig.PRUEBA`) |
| Manifiesto | `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT`, `BLUETOOTH`/`BLUETOOTH_ADMIN`/`ACCESS_FINE_LOCATION` (`maxSdk=30`), `FOREGROUND_SERVICE_CONNECTED_DEVICE`, servicio `connectedDevice` |

Para el hito 3, `EspCallSound` solo necesita un `EspLink`: cambiar a Wi-Fi sería otra implementación de esa interfaz.

### UUIDs (aleatorios, propios; mismos en `echo.cpp` y `EchoProtocol`)
- Servicio `6f1c0001-3b5a-4c8e-9d27-c1a4e5b0a001`; la placa anuncia ese UUID y se llama `Clawcharm-ESP`.
- **RX** `…0002…` app→placa, Write / Write sin respuesta.
- **TX** `…0003…` placa→app, Notify.
- **CTL** `…0004…` órdenes (Write) e informes (Notify).
(Todos con el sufijo `-3b5a-4c8e-9d27-c1a4e5b0a001`; solo cambia el primer grupo.)

> Desde el hito 5 (§8) las escrituras exigen enlace cifrado y emparejado (`WriteAuthenticated`), hay una quinta característica (OTA) y la placa no manda nada a quien no sea su dueño. Lo que sigue es como era en el hito 2.

Propiedades y permisos en la placa (la pila BLE rechaza combinaciones incoherentes): RX = Write|WriteNR + `WriteOpen`; TX = solo Notify + `None` (sin permiso de lectura; el CCCD lo crea la pila); CTL = Write|Notify + `WriteOpen`. Si la pila rechaza una, `echo::begin()` imprime `BLE: ERROR caracteristica(s) rechazada(s)…`, devuelve false, no anuncia y la pantalla muestra «BLE: ERROR». El protocolo para la app no cambia.

La app pide MTU 247 (carga útil 244 B) y prioridad de conexión alta; la placa pide 7,5-15 ms, latencia 0. El central decide: el intervalo real se ve en la pantalla de la placa y en el informe.

### Trama (RX y TX), little-endian, 13 bytes de cabecera
| Bytes | Campo |
|---|---|
| 0 | tipo: `1` ECO (app→placa), `2` ECO_RESP (placa→app), `3` FLUJO (placa→app, generada por la placa) |
| 1-4 | `seq`: contador de quien crea la trama |
| 5-8 | `t_app`: µs del reloj de la app al enviar (u32, da la vuelta); la placa lo devuelve sin tocar |
| 9-12 | `t_esp`: µs de la placa; en ECO_RESP, al **recibir**; en FLUJO, al **enviar** |
| 13… | audio μ-law 8 kHz (160 B = 20 ms, lo que da `UlawDown` por trama del micro) o relleno |

Una trama de 160 B de audio ocupa 173 B: 69 kb/s con cabecera a 50 tramas/s.

### Órdenes (CTL, primer byte)
`01 m` modo (0 = **eco puro**: devuelve exactamente los mismos bytes; 1 = **medida**: cambia tipo a 2, pone `t_esp`, cuenta saltos de `seq`; ambos ponen contadores a cero) · `02` reset · `03 len periodo_ms(u16)` la placa empieza a emitir FLUJO · `04` parar flujo · `05` informe.
Informe (notificación en CTL, 29 B): `85`, u32 ×6 = tramas recibidas, bytes recibidos, saltos de `seq` (tramas de la app que no le llegaron), tramas enviadas, fallos al notificar, tramas tiradas por cola propia; u16 MTU; u16 intervalo (×1,25 ms). Al conectar, la placa se reinicia a modo 0 y flujo parado.

### Cómo medir (nada de esto se ha hecho aún)
1. Flashear: `cd esp && pio run -t upload` (orden de Dani). Compila con `PLATFORMIO_CORE_DIR=$HOME/tools/pio-core $HOME/tools/pio-venv/bin/pio run -e sticks3`. La pantalla de la placa muestra conexión, MTU, intervalo y contadores.
2. App: `./gradlew :app:assembleDebug -Psecure=false` (con `source scripts/android-env.sh`, ver AGENTS.md; en este equipo hace falta `LC_ALL=C.UTF-8` y `JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8"`, y `--offline` ya funciona). Instalar en el móvil de prueba.
3. Ajustes → «Prueba BLE con la placa ESP» → **Conectar** (concede Bluetooth; en Android 14 el servicio exige el permiso antes) → esperar «Listo: MTU 247».
4. **Eco 10 s** en modo *medida* con 160 B cada 20 ms (una trama de micro real). Lee: pérdidas %, ida y vuelta (mín/media/p50/p95/máx), variación de subida, kb/s, y la línea «Placa» (saltos de contador = se perdieron al subir; los que faltan y la placa no vio = se perdieron al bajar).
5. **Flujo 10 s**: la placa emite sola; mide la bajada sin depender del móvil (pérdidas, variación de llegada, kb/s).
6. Repetir con 80/240 B y 10/40/60 ms, con el móvil a 1 m y a 5 m, pantalla apagada (comprobando que el servicio mantiene el enlace) y con otra app usando Bluetooth. Probar también *eco puro* (solo da ida y vuelta).
7. Criterio propuesto para seguir con BLE: pérdidas < 1 %, p95 de ida y vuelta < 120 ms, variación < 20 ms, a 20 ms/160 B, en ambos sentidos a la vez (el eco ya carga los dos).

Límites de la medida: los relojes de app y placa no se sincronizan, así que no hay latencia de un solo sentido; solo ida y vuelta (reloj de la app) y variaciones (diferencias dentro de cada reloj). `t_esp` de ECO_RESP es el momento de recepción en la pila, no el de envío; la espera en la cola de la placa queda dentro de la ida y vuelta. El eco no pasa por el códec ni por el micro/altavoz: mide el transporte, no el AEC ni el búfer de jitter del hito 3.

## 5. No verificado (hitos 1-2)
- **Hito 2, firmware**: compila (`pio run -e sticks3`, 950 KB de 3,3 MB de flash, 10,7 % de RAM, 0 avisos) pero **no se ha flasheado ni arrancado**. Sin comprobar: que la placa anuncie y acepte conexión, que `BLE.setMTU(247)` y `updateConnParams` surtan efecto con esa pila, que `notify(connHandle, datos, len)` no tire tramas a 50/s, y que M5Unified (micro/altavoz) y BLE convivan sin tropiezos.
- **Hito 2, app**: compila (`assembleDebug`) y pasan los tests JVM (20 suites, 9 nuevas en `EchoMeterTest`, más `ArchitectureTest`). Eso cubre formato, medidor y cuentas contra una placa simulada; **no cubre** `BleEspLink`, `EspService`, `EspActivity` ni permisos, que no se han ejecutado en ningún móvil ni emulador. Riesgos conocidos: orden de operaciones GATT (MTU antes de descubrir servicios), que el callback de escritura sin respuesta llegue siempre, `FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` en Android 14, y si la fila de Ajustes aparece sin estar emparejado con OpenClaw (`connection()` puede mostrarse solo emparejado).
- La prueba en ordenador de `frame.h` y la de Kotlin comparten un vector de cabecera; cambiar el formato exige tocar `frame.h`, `EchoFrame.kt` y este doc.
- Los textos de la pantalla de prueba no pasan por `tr()` (herramienta de medida).
- **Hito 1** (heredado): el firmware original se compiló de nuevo con el hito 2 incluido, pero sigue sin probarse en placa: no comprobé que `M5.Mic`/`M5.Speaker` funcionen en StickS3; botón A y eco serie por USB-CDC son supuestos; pines y códec los oculta M5Unified.
- `platformio.ini`: placa genérica `esp32-s3-devkitc-1` con flash 8 MB y PSRAM octal supuestos (confirmar con `esptool flash_id` o `ESP.getFreePsram()`); la plataforma pioarduino no está fijada a una versión (el build usó Arduino-ESP32 4.0.0): conviene fijarla.
- Cifras de BLE/Wi-Fi de la sección 2 (caudal, latencia, consumo) siguen siendo estimaciones, no medidas.
- No se tocó `/dev/ttyACM0` ni se flasheó. Sin commits ni push.

## 6. Hito 3: conversación por voz con la placa y el Pet en su pantalla

Una llamada normal de la app cuyo micro, altavoz y pantalla son los de la StickS3. Sin placa, o sin pedirlo, todo va por el móvil como siempre.

### Piezas
| | Dónde |
|---|---|
| Firmware: núcleo puro (μ-law, diezmado 16→8 kHz, cola, semidúplex) | `esp/src/voice_core.h`; prueba en el ordenador `esp/host/voice_test.cpp` |
| Firmware: tarea de audio (micro ↔ altavoz, búfer de jitter) | `esp/src/voice.cpp/.h` |
| Firmware: Pet (M5GFX, lienzo 135x240, formas simples) | `esp/src/pet.cpp/.h`; `main.cpp` lo pinta a ~15 fps |
| Firmware: protocolo (tipos MIC/SPK y órdenes) | `esp/src/frame.h`, `echo.cpp` (modo 2 = voz) |
| App: códec, ritmo y micro (puro, con tests) | `esp/domain/VoiceCodec.kt` (`Ulaw`, `Down8k`, `Up16k`, `MicFeed`, `LinePacer`), `VoiceCodecTest.kt` |
| App: sonido de la llamada por la placa | `esp/adapters/EspCallSound.kt` (decorador de `CallSound`), `EspLine`, `EspTone`, `EspFile` |
| App: Pet, sesión, reconexión | `EspPet.kt`, `EspCall.kt`, `EspSession.kt` |
| App: acceso | `esp/ui/EspTalkActivity.kt`; botón «Hablar con la placa» en Inicio |
| Cableado | `Wiring.kt`: `EspCallSound(AndroidCallSound(...))` |

### Protocolo (añadido al del eco; misma cabecera de 13 B)
- `0x04 MIC` placa→app: 160 B de μ-law 8 kHz (20 ms), 50/s. `0x05 SPK` app→placa: lo mismo hacia el altavoz. `seq` propio de cada sentido.
- Órdenes CTL: `10 on` SESION (la placa pasa a modo 2: abre micro, Pet «en llamada») · `11 mood flags` PET (mood = ordinal de `Mood`: IDLE 0, THINK 1, WORK 2, TALK 3, ERR 4, OFF 5; flags: 1 silenciada, 2 llamando/conectando) · `12` FLUSH (calla y vacía) · `13 on` PAUSA · `14 v` VOLUMEN.
- Caudal con cabecera: 173 B × 50/s = 69 kb/s por sentido; el eco ya midió 97 kb/s dúplex sin pérdidas.

### Micro → app
Micro a 16 kHz en trozos de 10 ms (2 ranuras de `M5.Mic`), quita continua, filtro FIR de 31 coeficientes (corte 3,6 kHz) y diezmado a 8 kHz, μ-law y trama MIC. En la app: μ-law → PCM, interpolación a 16 kHz y tramas de 320 muestras para el motor (`MicFeed`; si faltan tramas, rellena con silencio y las cuenta).

### App → altavoz
`EspLine` (un `VoiceLine`): remuestrea cualquier velocidad (24 kHz típico) a μ-law 8 kHz con filtro paso bajo y manda 1 trama/20 ms con 100 ms de adelanto (`LinePacer`; así el búfer de la placa ni se vacía ni se desborda). Da los tres avisos de `VoiceLine` (`started`, `written`, `drained`; este último se estima por el reloj: lo mandado + 80 ms). `kill` → FLUSH; `hold` → PAUSA (la placa deja de alimentar al altavoz; lo ya encolado, ≤80 ms, acaba). Los tonos (llamando, pensando) van igual, en bucle y sin mandar las tramas en silencio. Las voces que llegan como archivo (mp3/ogg) se decodifican en el móvil con `MediaCodec` (`EspFile`).

### Búfer de jitter y semidúplex (en la placa, `voice.cpp` + `voice_core.h`)
- Cola de 16 KB (2 s). El altavoz no empieza hasta tener 100 ms (o 200 ms sin más audio, para frases cortas). Pérdidas de hasta 5 tramas se rellenan con silencio; mayores se cuentan.
- Micro y altavoz no se abren a la vez (`M5.Mic.end()`/`M5.Speaker.begin()` alternos, como en el ejemplo oficial). Mientras suena, y 300 ms después del último sonido, el micro está cerrado y la placa manda tramas MIC de silencio (0xFF) para que el motor de la app siga recibiendo su reloj de 20 ms. En pausa (`hold`) el micro vuelve a oír a los 300 ms aunque quede audio en la cola. **No se puede interrumpir hablando mientras ella suena.**
- **Volumen (2027-01-01, sonaba muy bajo).** M5Unified configura la StickS3 con `magnification = 1`: a volumen 255 la salida no pasa del 12 % de la escala (−18 dBFS), y con el 180 que había por defecto quedaba en −24 dBFS. Ganancia digital sobre el PCM no ayuda a superar ese techo (satura a 16 bits antes de la atenuación). Ahora `SPK_MAGNIFICATION = 8` y `DEFAULT_VOLUME = 220` (en `voice_core.h`, los aplica `voice.cpp`; prueba en `esp/host/voice_test.cpp`):

  | Volumen | 70 | 120 | 170 | 220 (defecto) | 255 |
  |---|---|---|---|---|---|
  | Salida (dBFS) | −22,6 | −13,2 | −7,2 | −2,7 | −0,1 |

  Son unos +21,5 dB por defecto frente a antes, sin recorte digital. Por encima de 8, M5Unified recorta los picos a 16 bits (distorsiona, no desborda). Si el altavoz distorsiona o la placa se reinicia con batería, bajar a 4 (−6 dB). También sube 18 dB la prueba de grabar y reproducir del botón A.
- Botón lateral (B): volumen 70/120/170/220/255. Botón A: llama y cuelga (§7). La prueba de grabar y reproducir del hito 1 pasa a botón A **mantenido** con la placa sin conectar.

### Pet
`Presence.mood` de la app (el mismo que el Pet en pantalla) se manda cada vez que cambia y cada 2 s, con o sin llamada, mientras el enlace esté listo. En la placa: cuerpo coral, ojos que parpadean, boca que se mueve de verdad solo si suena el altavoz (`TALK`), burbuja de puntos (`THINK`), engranajes (`WORK`), X y «!» (`ERR`), gris con zetas (`OFF`, también sin móvil). Barra superior: punto de enlace, «llamando…/en llamada», micro/altavoz; pie: nombre del estado, nivel del micro y diagnóstico (mtu, intervalo, búfer, tramas, huecos, volumen).

### Reconexión
App: si el enlace se pierde y alguien lo quiere, busca a 1, 2, 4 y 8 s y después espera sin buscar (§7); al volver abre otra vez la sesión (`EspCall.reopen`). Placa: al desconectar cierra micro/altavoz y vuelve a anunciar. El enlace se queda abierto tras colgar mientras esté puesto «Mantener la placa conectada» (§7); sin eso, se suelta a los 15 s. El de la pantalla de prueba (Conectar) no se suelta.

### Cómo emparejar y probar (nada de esto está hecho)
1. Flashear (orden de Dani): `cd esp && PLATFORMIO_CORE_DIR=$HOME/tools/pio-core $HOME/tools/pio-venv/bin/pio run -e sticks3 -t upload`. Al arrancar la pantalla debe mostrar el Pet dormido y «sin movil».
2. Instalar `clawcharm-esp-voz-completo.apk` (`app.clawcharm.prueba`, se instala junto a la real). Emparejar con OpenClaw como siempre.
3. La primera vez se vincula con un código (§8). Inicio → **Hablar con la placa** → conceder Bluetooth → «Lista» → empieza la llamada. Comprobar: punto verde y «en llamada», tono de llamada por el altavoz de la placa, el Pet cambia (pensando/trabajando/respondiendo), se oye la respuesta, el micro se abre tras ~300 ms.
4. Mirar en la placa: `mic N spk N gap N` (gap = tramas perdidas o desbordadas; debe quedarse en 0) y `buf` (ms en cola; ronda 100-300 mientras habla).
5. Cortar la voz a mitad (colgar, silenciar, interrumpir desde la app), apagar y encender la placa en plena llamada (debe volver sola), alejar el móvil a 5 m, pantalla del móvil apagada.

### No verificado (hito 3)
- **Nada se ha ejecutado con la placa ni con un móvil.** Compilan firmware (0 avisos, 970 KB de flash, 17 % RAM) y app (`assembleDebug`); pasan 337 tests JVM (16 nuevos en `VoiceCodecTest`, 1 nuevo del caudal del flujo) y las pruebas de `esp/host` (`frame_test`, `voice_test`).
- Firmware: que `M5.Mic` y `M5.Speaker` se puedan alternar a 50-100 ms de coste sin chasquidos; que 10 ms por petición al micro (2 ranuras) dé tramas a tiempo; que `M5.Speaker.playRaw` a 8 kHz con 2 ranuras y trozos de 40 ms no se entrecorte; cómo suena el altavoz con la ganancia nueva (distorsión, consumo con batería, eco tras los 300 ms); volumen y ganancia del micro por defecto (`magnification` 16), sin AGC; si 300 ms de cola bastan contra el eco del propio altavoz; que dibujar ~15 fps no perturbe al audio (tarea de audio en núcleo 1, prioridad 6); que el lienzo 16 bit en PSRAM se cree (si no, cae a 8 bit); la orientación (se gira si M5GFX la da apaisada).
- App: toda la parte Android (`BleEspLink`, `EspService`, `EspTalkActivity`, permisos, `EspFile` con `MediaCodec`), los hilos de `EspLine`, y que el motor (VAD, `NearGate`, cortes) se comporte con el micro remoto: llega con ~40-100 ms más de retraso y en 8 kHz. Si el oído elegido en Ajustes es el del móvil (`PHONE`), escucha el micro del móvil, no el de la placa: usar el automático o el de OpenClaw.
- Lo que no hace: interrumpir hablando mientras suena; elegir oreja/altavoz/auriculares (se ocultan); sincronizar relojes (el «drained» es una estimación); ADPCM/Opus.
- `platformio.ini` sigue con la placa genérica y la plataforma sin fijar a versión.
- «Hablar con la placa» solo se ve con `-Pesp=true` (app normal, sin `PRUEBA`), en compilaciones de prueba (`-Psecure=false`) o tras haber conectado una vez con una placa.

## 7. Hito 4: botón de llamada, la mascota de la app y volumen

### Protocolo (todo little-endian)
| Sentido | Mensaje | Bytes |
|---|---|---|
| app→placa, CTL | `14` VOLUMEN | `[v]` lo aplica y lo guarda; sin valor, solo pregunta. Contesta siempre `93` |
| app→placa, CTL | `15` LLAMADA | `[estado][n]` estado: 0 sin llamada, 1 llamando/conectando, 2 en llamada, 3 falta la huella en el móvil, 4 no se pudo. `n`: última pulsación recibida (0, ninguna) |
| app→placa, CTL | `20` MASCOTA | seis `crc32 u32`, uno por `Mood`; 0 = sin imagen. Contesta `92` |
| app→placa, CTL | `21` IMG_INI | `[id][ancho][alto][crc32 u32]` empieza o reanuda. Contesta `91` |
| app→placa, RX | `06` IMG | `[id][posición u32][datos…]` cabecera de 6 B, hasta 238 B de datos |
| placa→app, CTL | `90` BOTON | `[n][quiere]` n = 1..255, distinto en cada pulsación; quiere: 1 llamar, 0 colgar o cancelar |
| placa→app, CTL | `91` IMG_ACK | `[id][estado][siguiente u32]` 0 seguir, 1 completa, 2 CRC mala, 3 rechazada, 4 no hay nada empezado |
| placa→app, CTL | `92` MASCOTA_FALTA | `[máscara]` bit m = falta la imagen del `Mood` m |
| placa→app, CTL | `93` VOLUMEN_ES | `[v]` al preguntar, al fijarlo y al tocar el botón B |

Las pruebas `esp/host/pic_test.cpp` y `BoardTest.kt` comparten vectores.

### Botón A
- Firmware: `ButtonTx` (`frame.h`), `echo::pressCall/tickCall`. Repite la pulsación cada 0,7 s (4 veces) hasta verla confirmada en LLAMADA. Lo que «quiere» sale de lo que enseña la pantalla: una pulsación atrasada no cuelga ni llama por error.
- App: `BoardButton`, `BoardCall` (reglas), `EspButton` (acción). Empieza con `calls.start()` sin abrir pantalla y cuelga con `calls.end()`. Si te está llamando tu agente, contesta. Durante la llamada hay un wakelock parcial (`EspCall`).
- Barra de la placa: «sin llamada», «llamando...» (ámbar), «en llamada» (verde), «llamada en movil» (va por el móvil), «huella en movil» (azul), «no se pudo» (rojo), «sin movil». Debajo del nombre, lo que hace el botón: «A: llamar / colgar / cancelar».
- El servicio `connectedDevice` se queda abierto: **Ajustes → Placa de Clawcharm → Mantener la placa conectada** (puesto de serie tras conectar una vez). Arranca al abrir la app, al encender el móvil y al actualizar. Con la placa ausente, 4 búsquedas y luego `autoConnect`. En espera pide un intervalo BLE tranquilo; rápido solo en llamada, medida o envío de imágenes.

### Llamar con el móvil bloqueado

De serie, el botón A pide huella si el móvil está bloqueado. Con el móvil desbloqueado siguen mandando «Para qué se pide» y «Cada cuánto se pide». Colgar no pide nada.

**Ajustes → Seguridad → Permitir llamar desde la placa con el móvil bloqueado**: con la placa vinculada y conectada, confirma el aviso y autentícate con la huella o la credencial segura de Android. Se crea una copia separada de la identidad de propietario, cifrada con Android Keystore pero sin exigir desbloquear el móvil para usarla. La copia está ligada a ese emparejamiento; al apagar el permiso, volver a vincular la placa o borrar el vínculo con OpenClaw se elimina. No da acceso antes del primer desbloqueo tras reiniciar.

- Solo para el botón A al **llamar o contestar**, con el móvil bloqueado y con el enlace BLE de §8 listo: bond de Android vigente y prueba fresca de identidad aceptada en el canal protegido de la placa. Android 29–35 no expone aquí una lectura directa del cifrado del enlace: se comprueba por el bond y por el intercambio con el firmware que solo responde en un enlace cifrado y autenticado. No vale ver la dirección de la placa ni estar conectado sin que se haya identificado.
- La llave no se mete en la caché de huella ni se ofrece al chat, los ajustes ni las demás pantallas. Usa su propio WebSocket, limitado en la app a las operaciones de voz y de la sesión de llamada. Necesita transcripción en OpenClaw (no abre el micrófono del móvil) y, si falla la placa, no pasa el audio al móvil, no se reanuda al reconectar y se cuelga al perder el enlace, desactivar el permiso o llegar a **30 minutos**. No mantiene la llave para enviar un resumen al chat ni prueba la voz rápida; contesta el agente directamente.
- La pantalla de estado de la llamada puede mostrarse sobre el bloqueo y encender la pantalla; allí no enseña el motivo ni los subtítulos. Android puede impedir abrirla automáticamente según los permisos de ventanas superpuestas, avisos/pantalla completa y los ajustes del móvil. La llamada de la placa no depende de que se abra esa pantalla.
- **Riesgo:** quien tenga la placa a mano puede usar **todos los permisos que tenga el agente** (casa, servidores, etc.) y oír sus respuestas. No distingue voces. Colgar no deshace órdenes ya enviadas. Tampoco protege frente a un móvil/app comprometidos ni a la extracción de secretos de una placa con acceso físico (§8). Si pierdes la placa, desactiva el permiso y olvida el emparejamiento Bluetooth. Déjalo apagado si no quieres asumir este riesgo.

**Prueba pendiente en móvil y placa reales:** bloquea y apaga la pantalla; inicia con A y contesta una entrante con A. Corta el Bluetooth en mitad: debe colgar sin pasar al móvil ni revivir al reconectar. Prueba con el permiso apagado y con el vínculo borrado; no debe haber acceso sin huella. Comprueba también que el chat sigue pidiéndola y que el aviso/pantalla aparecen con los permisos del móvil.

### La mascota de la app
- App: `EspPictures` toma los seis dibujos de `Art` (langosta con su color o la tuya); `PetPixels` los reduce por media de área a 135×150 como mucho (135×240 menos barra y pie), sobre el fondo de la placa, en RGB565; `PetTransfer` los manda. Mira cada 250 ms si cambian la mascota o su dibujo.
- Cada imagen se identifica por el CRC-32 de sus bytes: nombre, comprobación y detección de cambios. Solo viajan las que faltan; las caras iguales, una vez. La langosta ocupa 135×120 = 32 KB por cara, 194 KB las seis.
- Transferencia: hasta 12 trozos en vuelo, confirmación cada 6. Reanudar es siempre repetir IMG_INI: la placa contesta cuánto tiene (lo guarda en RAM aunque se corte el enlace; si se reinicia, esa imagen empieza de cero). Sin noticias en 1,5 s se reanuda; tras 5 intentos descansa 5 min. Se para durante llamadas y medidas.
- Placa (`pics.cpp`, `pic_core.h`): la mascota nueva se estrena entera; hasta entonces sigue la anterior, o la cara genérica si no hay. Se guarda en LittleFS (partición `spiffs`, `/pet/<crc>` y `/pet/map`), nunca durante una sesión de voz. Al arrancar comprueba los CRC.

### Volumen
Ajustes → Placa de Clawcharm → deslizador 0-255. Manda la placa, que lo guarda en NVS 1,5 s después del último cambio (defecto 220). La app pregunta al conectar y refleja el botón B; lo elegido sin placa se aplica al conectar. Límite: `MAX_VOLUME`, calculado de `SPK_MAGNIFICATION` (con 8 es 255, sin recorte); si se sube la ganancia, baja solo.

### No verificado (hito 4)
Nada se ha ejecutado en la placa ni en un móvil. Por comprobar: que `wasClicked` responda bien en la StickS3, los colores de la imagen (orden de bytes en `pushImage`) y el encaje con los adornos, el formateo de LittleFS en el primer arranque, la velocidad real de envío, el `autoConnect` tras horas, el consumo en espera, la llamada con la pantalla apagada en el móvil concreto (ahorro de batería del fabricante) y el aviso de la huella sobre el bloqueo. Si escucha el reconocedor del móvil (`PHONE`) y la app está en segundo plano, Android puede negarle el micrófono: usar el oído de OpenClaw.

Prueba: 1) flashear e instalar; 2) Inicio → Hablar con la placa, una vez; 3) esperar «mascota N%» y ver la tuya; apagar y encender la placa: debe seguir; 4) cambiar de mascota y de color; 5) mover el volumen en la app y con B, y reiniciar; 6) colgar y llamar con A: app abierta, en segundo plano, pantalla apagada y móvil bloqueado; 7) cortar el enlace a mitad del envío y comprobar que sigue.

## 8. Hito 5: emparejado seguro y firmware por Bluetooth

### Emparejado
LE Secure Connections con código: la placa enseña 6 cifras al azar (distintas en cada intento) y se escriben en el móvil. Comparación numérica descartada: obliga a pulsar en los dos lados y no protege más.

- **Un solo dueño.** El primer móvil que acierta el código queda como dueño (`bond/dueno` en NVS). Con dueño, la placa no se empareja con nadie más: ni enseña el código (avisa «ocupada: manten B 5s») ni deja que un móvil que copie la dirección del dueño borre el emparejado (`--wrap=ble_gap_repeat_pairing_event`; la librería de Arduino lo borraría).
- **Sin enlace seguro no hay nada**: RX, CTL y OTA exigen cifrado con código (`WriteAuthenticated`); las notificaciones (micro, botón) solo salen si el enlace es cifrado, con código, guardado, clave de 16 bytes, Secure Connections (`sm_sc_only` y comprobado además en la ficha guardada) y del dueño. Quien conecta y no se identifica se va a los 15 s (90 s si no hay dueño, para escribir el código).
- **La placa también se identifica.** Android no dice a la app si el enlace va cifrado, así que una placa falsa con la misma dirección podría no pedirlo. Al vincular, la app le da una clave de 32 bytes (`17 CLAVE`, solo se acepta una); en cada conexión pregunta `16 PRUEBA [16 al azar]` y exige `94 [HMAC-SHA256(clave, "clawcharm-placa" ‖ azar)]` antes de dar el enlace por listo.

| Qué hacer | Cómo |
|---|---|
| Vincular | Inicio → Hablar con la placa, o Ajustes → Placa de Clawcharm → Vincular la placa. Escribir el código |
| Borrar el móvil | Mantener el botón lateral (B) 5 s: cuenta atrás y «movil olvidado» |
| Otro móvil, app reinstalada, o el móvil la olvidó | B 5 s en la placa y Vincular en la app. Es siempre la misma receta |

**Protege de** que alguien en alcance escuche el audio, use el botón, mande audio u órdenes, cambie el firmware o se haga pasar por la placa. **No protege de** quien tiene la placa en la mano (B 5 s, o USB: no hay arranque seguro ni flash cifrada, y las claves se pueden leer), de otra app del mismo móvil con permiso de Bluetooth (Android comparte el emparejado entre apps), de interferencias o de alguien que ocupe la conexión unos segundos, ni de aceptar en el móvil un emparejado que no pide código (la app lo corta si Android se lo cuenta). Una placa **sin dueño** es de quien lea su pantalla.

### Pasar de la versión sin emparejado
Hace falta **un último flasheo por USB** del `factory.bin` en 0x0: el firmware anterior no sabe actualizarse y ese binario lleva el cargador con vuelta atrás. Borra NVS (volumen y emparejado); la mascota se conserva. Instalar **antes** el APK nuevo: el viejo, al reconectar, haría que Android pidiera emparejar por su cuenta, y la placa se quedaría con un emparejado que la app nueva no conoce (se arregla con B 5 s). La app nueva **no funciona** con el firmware viejo: dice que hay que actualizar por USB.

### Firmware por Bluetooth
Característica nueva `6f1c0005-…` (Write, Write sin respuesta, Notify). Mensajes y estados en `esp/src/ota_core.h` y `OtaProtocol.kt`.

1. `30 INI [tamaño][SHA-256]`. La placa mira que no haya llamada, que quepa (3,2 MB), que el firmware de ahora esté confirmado y la batería: **30 % o USB** para empezar, 20 % para seguir y aplicar; si no sabe leer la batería, solo con USB.
2. `31 DATOS [posición][≤239 B]`, hasta 16 en vuelo, confirmación cada 4. Va a la ranura que no se usa. Con el enlace cortado se guarda lo recibido y se sigue desde ahí; si la placa se reinicia, se empieza de cero.
3. Al ver la cabecera comprueba que es un ESP32-S3 y que se llama `clawcharm-sticks3` (`app_desc.c`). Importa: un Arduino cualquiera se da por bueno él solo al arrancar y ya no habría vuelta atrás.
4. Entera: `esp_ota_end` y SHA-256 **releyendo la flash**. Solo entonces `32 APLICAR` cambia de ranura y reinicia.
5. El nuevo arranca «a prueba». La app lo enseña y pide confirmar (`35 [huella]`). Sin confirmar en **180 s** vuelve al anterior; lo cuenta una tarea propia que empieza antes que pantalla, audio y Bluetooth. Si se cuelga, se reinicia o se apaga antes, lo descarta el cargador.

Durante el envío las llamadas van por el móvil y la mascota no se escribe. El envío sigue con la pantalla apagada.

**De dónde sale el `.bin`.** Archivo elegido, o enlace `http://…/firmware.bin#sha256=<64 cifras>`. El http de la LAN va sin cifrar: la suma va en el enlace (lo de detrás de `#` no llega al servidor) y es obligatoria. Vale lo que valga el sitio por donde llegue el enlace. Con un archivo no hay con qué comparar: la app enseña la suma y la comparas tú. El firmware **no va firmado**: quien manda es el móvil vinculado.

`esp/firmware.sh` compila, pasa las pruebas y deja en `esp/dist/` (fuera de git) `…firmware.bin` (Bluetooth), `…factory.bin` (USB) y `.sha256`. Para publicar el primero, ejecuta `FIRMWARE_PUBLISHER=/ruta/al/publicador esp/firmware.sh --enlace`. El publicador debe ser un script ejecutable que reciba la ruta absoluta del binario y escriba solo su URL HTTP, accesible desde el móvil y sin fragmento. El script de firmware añade `#sha256=…` antes de imprimir el enlace. Subir `FW_VERSION` en `platformio.ini` en cada entrega.

**Reglas para los firmwares siguientes**: no quitar ni reordenar características (Android recuerda la tabla de las placas emparejadas); no cambiar `PROJECT`; conservar `ota::boot()` lo primero de `setup()`, `verifyRollbackLater()`, `bond.cpp` y el canal OTA. Un firmware que arranque, se confirme y tenga el OTA roto solo se arregla por USB. El OTA no cambia el cargador ni la tabla de particiones.

### Cuándo puede quedar inutilizable
Una imagen cortada, estropeada, ajena o que no arranca no la deja sin firmware: la ranura en marcha no se toca. Quedan: confirmar un firmware con el OTA o el Bluetooth rotos; un fallo de la propia flash; cortar el flasheo por USB. Las tres se recuperan por USB con el `factory.bin` (el modo de descarga está en la ROM del chip).

### Comprobado y no comprobado
- En el ordenador: `esp/host/ota_test.cpp` (SHA-256 con los valores oficiales, HMAC, recepción con huecos y cortes, cabecera, batería, quién entra) y `OtaTest.kt` (los mismos bytes, envío completo contra una placa simulada, cortes, vuelta atrás, app cerrada a mitad, identidad). Mirado en el binario: el gancho de reemparejado está enlazado, la pila rechaza el emparejado antiguo con `sm_sc_only`, avisa del cifrado después de guardar las claves, y el cargador marca «a prueba» y descarta al segundo arranque.
- **Nada se ha ejecutado en la placa ni en un móvil.** Por comprobar: el diálogo del código en el móvil concreto, que reconecte cifrando solo, los dos métodos no oficiales de Android (`removeBond`, `refresh`; si faltan, la app lo dice o se olvida a mano en Ajustes), la lectura de batería y USB, la velocidad de envío, que borrar flash no corte el enlace, y la vuelta atrás real.

### Prueba
1. Instalar el APK, flashear el `factory.bin` por USB y vincular. Comprobar llamada, botón A, mascota y volumen.
2. Apagar y encender la placa: reconecta sin pedir código. Con otro móvil (nRF Connect): no debe poder escribir ni recibir nada.
3. Subir `FW_VERSION`, ejecutar `esp/firmware.sh --enlace` con `FIRMWARE_PUBLISHER` configurado, pegar el enlace y actualizar. Confirmar.
4. Con el USB a mano: otra versión más y **no** confirmar; a los 3 min debe volver. Repetir apagando la placa nada más arrancar.
5. Cortar el Bluetooth del móvil a mitad del envío y volver; probar con la batería por debajo del 30 %; probar el `factory.bin` y un `.bin` ajeno: los rechaza.
6. B 5 s: el móvil deja de entrar hasta vincular de nuevo.

## 9. Llamada de placa y PTT (firmware 3.15.1-2)

- **A** inicia/contesta y cuelga en la placa. Una llamada normal iniciada o contestada en el móvil sigue en el móvil: **A no puede colgarla**. Si hace falta autenticación para A, Android puede abrir la huella o credencial del sistema. La pantalla `EspCallActivity` y la notificación de la llamada de placa solo muestran estado; no tienen botones de contestar, silenciar, interrumpir ni colgar. Atrás minimiza. No se enciende la pantalla para una llamada que ya está autorizada.
- La placa tiene su propio WebSocket, crea una sesión nueva sin bifurcar el chat y no le manda resumen. Necesita transcripción remota de OpenClaw. Si se pierde BLE, la llamada termina: no se reanuda ni cae al micro/altavoz del teléfono. Sigue disponible la autorización de A con el móvil bloqueado de §7.
- **En llamada, mantén B** y espera «Micro abierto» para hablar; **suelta B** al acabar. Si está sonando el altavoz, o durante la cola antieco (~300 ms), B no abre el micro. Si mantuviste B durante el audio, suelta y pulsa de nuevo. Deja un instante tras la última sílaba: al soltar se descarta la captura aún en tránsito dentro del micro. La placa no envía tramas MIC en reposo; Android genera solo el silencio técnico que necesita el reconocedor para cerrar frases.
- **Fuera de llamada:** toque breve de B (<1 s) cambia volumen, mantener B 5 s desvincula con cuenta atrás. El deslizador de la app sigue funcionando en llamada. B iniciado en llamada o que se cruza con ella **no** desvincula, aunque se cuelgue sin soltarlo. Suelta y vuelve a pulsar para desvincular.
- CTL `18 [on][token]` inicia/cierra PTT; `96 [token]` confirma apertura. Sin confirmación en 5 s se corta. La orden anterior `10 01` ya no abre el micro. El APK y el firmware anteriores no son compatibles **para voz** con el otro nuevo; el mismo vínculo, la actualización BLE y la vuelta atrás se conservan.

**Prueba física pendiente:** con el teléfono bloqueado, A (con y sin permiso de §7), intenta tocar la pantalla y una notificación; solo A debe colgar. Habla con B suelto, repite con B pulsado y vuelve a hablar tras soltarlo. Mantén B durante una respuesta y más de 5 s; no debe cortar la voz ni olvidar el vínculo, incluso si cuelgas con A sin soltar B. Fuera de llamada prueba toque de volumen y desvinculación a 5 s. Comprueba también llamada normal, corte de BLE, OTA y rollback sin confirmar.
