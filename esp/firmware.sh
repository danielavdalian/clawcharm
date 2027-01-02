#!/usr/bin/env bash
# Compila el firmware, pasa las pruebas del ordenador y guarda los binarios y SHA-256 en DIST_DIR (esp/dist/ por defecto):
#   clawcharm-sticks3-<versión>.firmware.bin   para actualizar por Bluetooth desde la app
#   clawcharm-sticks3-<versión>.factory.bin    completo, para grabar por USB en 0x0 (borra el emparejado y el volumen)
# Con --enlace, usa el script indicado en FIRMWARE_PUBLISHER para publicar el primero y escribe el enlace con la suma para pegarlo en la app.
# No graba ninguna placa. La versión se cambia en platformio.ini (FW_VERSION).
set -euo pipefail
cd "$(dirname "$0")"
export PLATFORMIO_CORE_DIR="${PLATFORMIO_CORE_DIR:-$HOME/tools/pio-core}"
PIO="${PIO:-$HOME/tools/pio-venv/bin/pio}"
B=.pio/build/sticks3
OUT="${DIST_DIR:-dist}"
PUBLISHER="${FIRMWARE_PUBLISHER:-}"
if [[ "${1:-}" == --enlace && ( "$PUBLISHER" != /* || ! -f "$PUBLISHER" || ! -x "$PUBLISHER" ) ]]; then
  echo "Con --enlace, indica la ruta absoluta de un script ejecutable en FIRMWARE_PUBLISHER." >&2
  exit 1
fi

"$PIO" run -e sticks3
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
for t in frame voice ptt pic ota screen; do
  g++ -std=c++17 -Wall -Isrc "host/${t}_test.cpp" -o "$T/$t"
  case "$t" in
    ota) "$T/$t" "$B/firmware.bin" ;;
    screen) if [ -n "${SCREEN_PREVIEW:-}" ]; then "$T/$t" "$SCREEN_PREVIEW"; else "$T/$t"; fi ;;
    *) "$T/$t" ;;
  esac
done

V=$(dd if="$B/firmware.bin" bs=1 skip=48 count=32 status=none | tr -d '\0')
[[ "$V" =~ ^[0-9A-Za-z.-]+$ ]] || { echo "versión rara en el binario: $V" >&2; exit 1; }
S=$(stat -c %s "$B/firmware.bin"); [ "$S" -le $((0x330000)) ] || { echo "no cabe en la ranura: $S bytes" >&2; exit 1; }
mkdir -p "$OUT"
N=clawcharm-sticks3-$V
install -m 644 "$B/firmware.bin" "$OUT/$N.firmware.bin"
install -m 644 "$B/firmware.factory.bin" "$OUT/$N.factory.bin"
(cd "$OUT" && sha256sum "$N.firmware.bin" "$N.factory.bin" | tee "$N.sha256")
if [ "${1:-}" = --enlace ]; then
  URL=$("$PUBLISHER" "$(realpath "$OUT/$N.firmware.bin")")
  echo "$URL#sha256=$(sha256sum "$OUT/$N.firmware.bin" | cut -d' ' -f1)"
fi
