# CYLO / WalkPrint protocol investigation

## Confirmed on the CYLO 436402
BLE name CYLO BTPRINTER; bonding works; ISSC service 49535343-fe7d-4ae5-8fa9-9fafd205e455; TX 49535343-8841-43f4-a8d4-ecbe34729bb3 (WRITE and WRITE NO RESPONSE); RX 49535343-1e4d-4bd9-ba61-23c647249616 (READ, NOTIFY); CCCD 00002902-0000-1000-8000-00805f9b34fb. Label states battery 3.7 V 1200 mAh, input 5 V 1 A. The tester successfully printed test patterns, photos and QR codes with KittyPrint 0.1.0 on the physical printer. No WalkPrint packet capture is available.

## Likely A35 / YHK hardware family

The CYLO 436402 appears to be a rebranded A35-family mini thermal printer.
This is a supported inference, not a confirmed OEM or PCB identification.

- [B&M's CYLO listing](https://www.bmstores.co.uk/products/cylo-mini-portable-thermal-printer-pink-4364021) identifies the retail product code as 436402.
- [A35 WalkPrint retail specifications](https://www.apfelkiste.ch/mini-bluetooth-thermodrucker-200-dpi-etiketten-notizen-fotos-gruen-355760.html) list 200 DPI, 57 mm paper, a 1200 mAh battery and 5 V / 1 A input, matching the CYLO's observed specifications (nominal DPI has not been measured).
- [reneezmp/yhk-ble-printer](https://github.com/reneezmp/yhk-ble-printer) identifies its tested YHK-0E50 as an A35, with a 384-dot raster, 57 mm paper, identical service and RX UUIDs, and the same YHK start and GS v 0 raster commands. Its write characteristic is 49535343-6daa-4d02-abf6-19569aca69fe, not the CYLO's 8841 characteristic. KittyPrint already supports both write UUIDs.
- [Other A35 listings](https://www.mytrendyphone.co.uk/shop/a35-bluetooth-thermal-373175p.html) advertise AumiLabel rather than WalkPrint. Model name, enclosure and UART service alone do not establish firmware or protocol compatibility.

The CYLO profile is a reasonable starting point on WalkPrint-compatible A35 variants. Only the CYLO-branded unit has been physically tested with KittyPrint; other A35/YHK devices need their own compatibility and sustained-print tests. The 200/203 DPI distinction is nominal until actual dot pitch is measured.

## Actual reference repositories inspected

| Source and revision | Relevant findings | Licence observed |
|---|---|---|
| [reneezmp/yhk-ble-printer](https://github.com/reneezmp/yhk-ble-printer) 7089561, yhk-printer-final.py | YHK-0E50 over BLE; alternate ISSC TX 6daa, matching RX. Init/start, per-row GS v 0, 384 dots, MSB-first, 10 ms row pause, LF only at end. | No licence file |
| [drewdevaughn/PrintPal](https://github.com/drewdevaughn/PrintPal) bb79917, printpal/protocol.py and transport.py | Exact CYLO service/TX/RX match; chooses ESC/POS-like YHK profile with 8841 priority. Supports whole and single-row rasters, ASCII status queries, 250 ms command and 10 ms chunk defaults. Strongest BLE evidence. | GLWT public licence |
| [abhigkar/YHK-Cat-Thermal-Printer](https://github.com/abhigkar/YHK-Cat-Thermal-Printer) 64caf7a, cat-printer.py | Classic RFCOMM port 2; 384 dots, same start, init, raster and feed; whole bitmap, 180-degree rotation for orientation. Queries status, serial, product. | No licence file |
| [tomek10861/yhk-84bb-thermal-printer](https://github.com/tomek10861/yhk-84bb-thermal-printer) 13ab6f0, src/thermal_printer/commands.py and printer.py | YHK over RFCOMM; same initialisation and start sequence; whole raster, status text, supports rendered codes and PDFs. Not equivalent to BLE transport. | No licence file |
| [dasistdaniel/CatPrinter](https://github.com/dasistdaniel/CatPrinter) ffbae8c, catprinter/printer.py | YHK via SPP; explicitly identifies WalkPrint sending 1D 49 F0 19 (density 25). 384 dots/203 dpi, chunk 256 / 30ms, reports thermal stalls and DLE EOT 3 hot bit in its own firmware. | MIT |
| [rbaron/catprinter](https://github.com/rbaron/catprinter) 20fe5b7, catprinter/cmds.py and ble.py | AE-family GATT; 51 78 framed commands, CRC-8, LSB-first dot packing. Distinct from CYLO despite similar enclosure. | MIT |
| [eraldonio/funprint](https://github.com/eraldonio/funprint) 8d9b893, src/funprint/protocol.py and client.py | AE30/AF30, AE01 control/AE03 data; 22 21 header, CRC-8, raw raster split into two 24-byte writes. Distinct protocol. | MIT |

All seven repositories were successfully retrieved and source inspected. No third-party reference implementation is bundled or translated; implemented independently from command facts. No code from repos without explicit licence reused.

## Candidate default: YHK / WalkPrint

* ESC @ (1B 40), wait 300 ms.
* YHK start (1D 49 F0 19), wait 300 ms. WalkPrint density value per dasistdaniel reference; kept fixed, no heat adjustment.
* GS v 0: 1D 76 30 00 xL xH yL yH. Width in bytes (48 for 384), height in rows. Black dot is 1; most significant bit is leftmost; row-major. Pad unused bits white. Send 16 rows per raster command by default, no LF between frames. Adjustable row grouping up to 64.
* 0A four times at end; configurable 0–16.
* Standard ESC/POS fallback omits YHK start. No inference of full ESC/POS compatibility.

Transport defaults: MTU request 247; Android may negotiate 517 on newer versions. Cap payload to configured packet size AND MTU−3 AND 512. 180 bytes, write with response, wait for Android completion callback, 10 ms interpacket and 12 ms interframe delay. Hardware testing showed smooth successful printing with the 180-byte / 10 ms / response / 16-row configuration. Faster unpaced settings caused the printer to stop during long images. The Diagnostics preset restores this profile, but printer firmware and negotiated MTU vary; adjust if your printer does not print correctly. Can raise packet size if longer writes are supported; some UART firmwares require an entire 56-byte row in one write, so test 56-byte packets if split frames fail and MTU permits. Response mode can be changed; write completion is not printer-buffer acknowledgement. No application-level flow control demonstrated for this exact hardware. For long jobs, reduce speed or use row frames and observe output. No automatic retransmission after partial prints. Thermal stall handling remains hardware-dependent.

Status candidates: 1E 47 03 (status), 1D 67 39 (serial), 1D 67 69 (public model). ASCII comma-separated KEY=VALUE seen in PrintPal; collect raw notifications and parse best-effort in diagnostics. No verified CYLO status field mapping, battery calibration or paper bits. Do not reuse PrintPal's 6.4–8.4 V battery formula on this 3.7 V-labelled device. No battery percentage or paper indicator is fabricated. Notifications may be fragmented; diagnostic parsing is best-effort, raw hex authoritative.

No direct physical device access from the build environment. Physical hardware results confirm successful raster printing and orientation on the CYLO. The nominal 203 DPI, exact physical paper dimensions, status fields and maximum reliable job length remain to be verified.
