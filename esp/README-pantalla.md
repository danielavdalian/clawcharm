# Pantalla de la StickS3

Vista RGB565 de **135 × 240**. La mascota ocupa el centro; abajo están el turno de audio,
el estado, la acción del botón **A** y el volumen. **A** sigue siendo llamar/colgar
(o cancelar una llamada pendiente en el móvil); **B** sigue recorriendo los escalones de volumen,
y mantenerlo 5 s desvincula el móvil. Las pantallas del código BLE y la actualización tienen
prioridad; el firmware a prueba conserva la cuenta atrás de confirmación.

- Bluetooth indica que hay un enlace físico; el candado solo aparece cuando ese enlace es el
  autenticado y cifrado con el móvil vinculado. No es el bloqueo de pantalla del móvil.
  Si el móvil pide desbloqueo, se muestra «Desbloquea en tu movil».
- El porcentaje de batería viene de `M5.Power.getBatteryLevel()` (estimación de la StickS3 a
  partir de la tensión de la celda). `--%` indica que no se obtuvo un valor. El rayo viene de
  `M5.Power.isCharging()`, no de inferir carga por tener USB.
- El volumen mostrado es el ajuste vigente de la placa (0–255 convertido a %), no el del
  móvil. Las barras responden a niveles del audio, no a una animación prefijada: pico de micro y
  pico estimado del último bloque PCM que alimenta el altavoz, teniendo en cuenta volumen y
  ganancia. La actividad local del canal manda sobre el estado de «Hablando», y el micro se
  muestra tachado cuando suena el altavoz o está silenciado. En reposo las barras grises no son una medida.
- Las imágenes sincronizadas siguen en la misma caché de la placa. Se muestran a su tamaño
  original, con el fondo RGB565 de la app; la respiración es un desplazamiento de 1 px, no un
  cambio de forma. Al hablar alterna entre las variantes de habla y reposo si existen; sin
  mascota sincronizada usa los dibujos originales de Clawcharm y un parpadeo solo de esos ojos.
- La pantalla normal no muestra MTU, búfer, tramas ni otros contadores.

## Compilación y vista previa sin usar hardware

Desde el checkout:

```sh
mkdir -p esp/dist/pantalla
DIST_DIR=dist/pantalla SCREEN_PREVIEW=dist/pantalla/pantalla.ppm ./esp/firmware.sh
(cd esp/dist/pantalla && sha256sum -c ./*.sha256)
ffmpeg -i esp/dist/pantalla/pantalla.ppm -vf scale=iw*2:ih*2:flags=neighbor esp/dist/pantalla/pantalla.png
```

La vista previa usa el mismo render RGB565 que el firmware, con lecturas de ejemplo.
`host/screen_test.cpp` verifica estados, acción A, iconos, límites y que no se pinte
sobre un Pet sincronizado. El script también ejecuta las suites de protocolo, voz,
imágenes y OTA. Los dos binarios se separan de los anteriores sin modificar la versión de
`platformio.ini`: el firmware de esta prueba conserva la etiqueta interna `3.15.1-1`.

Comprobación pendiente con placa: porcentaje y rayo al conectar/desconectar USB,
pantalla vertical, selección y conservación del Pet tras reinicio, semidúplex durante una
llamada real, código de vinculación y confirmación/retroceso OTA. Nada de ello requiere
grabar la placa para verificar la compilación o la vista previa.
