// Con qué nombre y versión se presenta este firmware. Sustituye al de serie de Arduino («arduino-lib-builder»): la placa solo
// acepta por Bluetooth imágenes con este project_name (ota_core.h), y la app enseña la versión.
// La huella (app_elf_sha256) la rellena esptool al crear el .bin.
#include <esp_app_desc.h>

#ifndef FW_VERSION
#error "Falta FW_VERSION en platformio.ini"
#endif

const __attribute__((section(".rodata_desc"))) esp_app_desc_t esp_app_desc = {
  .magic_word = ESP_APP_DESC_MAGIC_WORD,
  .version = FW_VERSION,
  .project_name = "clawcharm-sticks3",
  .idf_ver = IDF_VER,
  .min_efuse_blk_rev_full = 0,
  .max_efuse_blk_rev_full = 199,
  .mmu_page_size = 16,
};
