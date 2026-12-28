# Printer profiles

Profiles are lightweight, portable configuration files. Use the printer
profile manager in KittyPrint to save, import, apply or export them.

## File format

Download the [tested CYLO profile](profiles/CYLO-436402.kittyprint-profile.txt)
as an example. The CYLO 436402 appears to belong to the A35/YHK family,
so WalkPrint-compatible A35 owners can try this profile as a starting point.
Other A35 firmware variants are not verified; run the compatibility test and
adjust the transmission settings if necessary. See the [protocol notes](PROTOCOL.md)
for the evidence and limitations.

Version 1 is UTF-8 Java properties text, normally saved as
`.kittyprint-profile.txt`. A profile contains the following required keys:

```properties
format=kittyprint-printer-profile
version=1
name=CYLO 436402
protocol=WALKPRINT
packetSize=180
packetDelay=10
response=true
rows=16
feed=4
width=384
```

| Key | Meaning |
|---|---|
| `format` | KittyPrint printer profile identifier |
| `version` | Format version; currently 1 |
| `name` | Friendly profile name, 1–80 characters |
| `protocol` | `WALKPRINT` or `ESC_POS` |
| `packetSize` | 20–512 bytes; delivery remains limited by negotiated MTU |
| `packetDelay` | 5–1000 milliseconds |
| `response` | `true` or `false` for writes with or without response |
| `rows` | 1–64 raster rows per command |
| `feed` | 0–16 final feed lines |
| `width` | Supported print width in dots: 128, 192, 256, 320 or 384 |

Files larger than 16 KiB, missing settings, unsupported revisions or invalid
values are rejected. The name is not a Bluetooth device identifier. Profile
files never contain printer addresses, connection logs, print history, app
appearance or reconnection preferences. Don't put personal information in the
friendly name.

Importing saves a new named profile without applying it; duplicate names can
be changed, and a suggested unique name is provided. Applying a saved profile
changes transmission and paper settings only. The printer still needs to be
connected separately. A profile does not establish that different hardware
uses the same command protocol.

When sharing a profile, include the printer model and any relevant hardware
testing observations. Use the compatibility test first on unfamiliar hardware.
