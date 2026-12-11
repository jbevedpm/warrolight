# Backups de firmware (Joya Bikes)

Volcados completos de la flash de placas ESP8266, leídos con `esptool read-flash`
sin modificar las placas. Sirven para dejar una placa exactamente como estaba.

| Archivo | Rol | Chip / MAC | Firmware detectado | Fecha |
|---|---|---|---|---|
| _pendiente_ | emisor | ESP8266EX, e8:9f:6d:93:c6:ca, 4MB, CH340 | Warrolight ESP-NOW Gateway (`arduino/espnow-gw-serial`, Serial a 460800, canal 7) | 2026-12-11 |
| _pendiente_ | receptor | | | |

Notas del emisor: la imagen activa ocupa 0x1000–0x43db7. Más allá de ese final
quedan restos de un firmware joyabikes anterior (painlessMesh, SSID `joyabikes`),
que es el que está en `arduino/joyabikes-painlessmesh`.

## Cómo hacer un backup

```bash
esptool --port /dev/cu.usbserial-XXX --baud 115200 read-flash 0 ALL joyabike-ROL-MAC-FECHA.bin
```

A 460800 baud el CH340 dio errores, por eso 115200 (unos 6 minutos para 4MB).

## Cómo restaurar

Esto **sobrescribe** la placa entera:

```bash
esptool --port /dev/cu.usbserial-XXX --baud 115200 write-flash 0x0 joyabike-ROL-MAC-FECHA.bin
```

Verificar después con `esptool verify-flash 0x0 joyabike-ROL-MAC-FECHA.bin`.
