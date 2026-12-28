# KittyPrint

KittyPrint is a privacy-friendly, open-source Android app for the **A35 mini
thermal printer (200 DPI)** and compatible WalkPrint / YHK printers, including
models sold under different brand names. It's designed as an offline alternative
to proprietary printer apps, with more control over photos, labels, text and
custom print layouts.

There are no accounts, adverts, tracking or cloud services, and the app doesn't
even request Internet permission.

## Printer support

The A35 is a compact Bluetooth thermal printer available under various brands
and retail names. WalkPrint-compatible A35 / YHK variants use a 384-dot print
head, approximately 200 DPI resolution and 57–58 mm thermal paper.

KittyPrint was developed and tested on the **CYLO Mini Thermal Printer (436402)**,
which appears to be a rebranded A35. This unit advertises itself as
`CYLO BTPRINTER` over Bluetooth Low Energy.

The [A35 / YHK-0E50 BLE implementation](https://github.com/reneezmp/yhk-ble-printer)
documents the same print width, UART service and WalkPrint raster commands,
while [retail A35 specifications](https://www.apfelkiste.ch/mini-bluetooth-thermodrucker-200-dpi-etiketten-notizen-fotos-gruen-355760.html)
match the CYLO's paper, battery and charging specifications.

| Printer | Protocol | Status |
|---|---|---|
| A35 / YHK-0E50 (WalkPrint variants) | WalkPrint / YHK | Likely compatible; independently documented protocol |
| CYLO Mini Thermal Printer (436402), suspected A35 rebrand | WalkPrint / YHK | Tested with KittyPrint: text, test patterns, photos and QR codes |
| Other A35 rebrands and WalkPrint / YHK printers | WalkPrint / YHK | Potentially compatible; not yet tested |
| ESC/POS printers with the supported BLE UART service | ESC/POS raster | Experimental |

The A35 name and enclosure are not a guarantee of compatibility: some variants
use different firmware or companion apps. The exact OEM identity of the CYLO
unit has not been independently confirmed. If your printer is sold under a
different name, check its original companion app and try the compatibility
pattern in Diagnostics. See the [protocol documentation](docs/PROTOCOL.md)
for the technical evidence.

Hardware testing was carried out with a Google Pixel 9 running Android 17.
KittyPrint supports Android 8.0 and newer, though the full range of Android
versions hasn't been tested yet.

## Getting started

Install the APK from the [releases page](../../releases) once a release is
published. If Android asks, allow installation from the app you opened the APK
with.

1. Turn the printer on and disconnect it from WalkPrint or any other app.
2. Open KittyPrint → **Printers** → **Find printers** and grant the Bluetooth
   permissions.
3. Select your printer and open **Diagnostics**.
4. For a WalkPrint-compatible A35 or its CYLO rebrand, select **CYLO recommended
   profile** and print the compatibility pattern. On unfamiliar variants, start
   with the conservative profile and adjust the settings if necessary.

### Printer settings

The following settings were verified on the CYLO-branded printer and are a
useful starting point for other WalkPrint-compatible A35 variants. In the app,
these settings are available as **CYLO recommended profile**.

| Setting | Value |
|---|---|
| Protocol | WalkPrint / YHK |
| Packet size | 180 bytes |
| Delay between packets | 10 ms |
| Write with response | On |
| Raster rows per frame | 16 |
| Print width | 384 dots |

If your printer prints slowly, stops partway through a job or produces broken
images, adjust the transmission settings in Diagnostics. You may need smaller
packets or a longer delay depending on the printer and its firmware. The
conservative settings are also available as a fallback. Actual packet size is
limited by Bluetooth's negotiated MTU.

### Sharing printer profiles

Open **Printers → Printer profiles** (or **Diagnostics → Manage printer
profiles**) to save your current working settings under a name, apply a saved
profile or export it as a `.kittyprint-profile.txt` file. You can share this
file with other KittyPrint users. They can import it, review its settings, save
it and explicitly apply it to their own printer.

The [tested CYLO profile](docs/profiles/CYLO-436402.kittyprint-profile.txt) and
conservative profile are built in and can be
exported too. Profiles include only the printer protocol, packet size, delay,
write mode, raster rows per frame, printable width and final feed. They don't
include a Bluetooth MAC address, print history or personal app preferences.
Importing a profile never connects to a printer or starts a print job.

A shared profile is not proof of compatibility with every printer or firmware.
Start with the compatibility test, and adjust settings if needed. See the
[profile format](docs/PRINTER_PROFILES.md) and the
[protocol notes](docs/PROTOCOL.md) for technical details.

## What it does

### Custom layouts

The paper is a continuous canvas rather than a fixed-size page. Set its length
from 10 mm to 1.5 m, or use **Fit** to shorten it to the content. Add multiple
images, text and QR codes, then arrange them wherever you like. If you resize
an element beyond the bottom of the canvas, the paper grows automatically
(up to 1.5 m); scaling down does not shorten it until you use **Fit**.

Tap an element to select it. Drag the move handle in its upper-left corner or
the resize handle in its lower-right corner. Swiping across the rest of the page
scrolls normally, even if one image fills the whole paper. Use the zoom control,
Top and Bottom shortcuts, or **Size / position** for more precise changes
without hunting for a handle.

Select an image and open **Image treatment** to adjust its brightness, contrast,
gamma, threshold, inversion and dithering independently of the other images.
The adjustments are non-destructive and saved with the project.

**Preview / print** shows the exact monochrome bitmap that will be sent to the
printer, including any blank space you've left on the canvas. You can save and
reopen layouts to edit or print them again.

### Image cropping

When you choose an image, KittyPrint opens a crop grid before importing it.
Drag the corners or edges to resize the selection, or drag inside it to move it.
Choose **Import crop** to use the selected region or **Import whole image** to
keep the original composition. The crop is read from the original file before
resizing for print, retaining detail when you select a small part of a photo.
This also works with multiple images added to a custom layout.

### Text, photos and labels

- Unicode text rasterised on the phone, including Japanese, with different fonts,
  sizes, alignments, styling, margins and borders.
- Photo scaling, rotation, adjustable cropping and tone controls.
- A fixed, live monochrome preview with zoom, panning and a full-screen view;
  adjustment controls scroll independently. Reset all restores the default
  image treatment, size, rotation and paper margins.
- Threshold, Floyd–Steinberg, Atkinson, ordered Bayer and Jarvis–Judice–Ninke
  conversion, with photo, illustration, anime and line art presets.
- Text-first label templates for storage, dates, prices, notes and checklists.
  Use Custom layout for more freedom when arranging a label.

### Documents and codes

- Open PDFs, text files and images, including through Android's share menu.
- Print PDF pages or a page range.
- Generate QR Code, Code 128, Code 39, EAN-13, EAN-8 and UPC-A locally, without
  dithering the codes.

The app also keeps saved projects and optional print history in its own local
storage. Uninstalling it removes this data. No Android system PrintService is
included at present.

### Diagnostics

The diagnostics page is useful for testing new printers: it shows the discovered
GATT services and characteristics, negotiated MTU, connection logs, notification
data and configurable transmission settings. It has test patterns, feed and
status commands, raw hexadecimal transmission, and log export.

The app does not display a made-up battery percentage or paper status. Those
fields still need verification on individual printer firmware versions.

## Building from source

KittyPrint uses Kotlin, Jetpack Compose, Material 3, Android's Bluetooth GATT
APIs and DataStore. You'll need Android Studio or the command-line tools, a
JDK 17 or newer, Android SDK Platform 36 and Build Tools 36.0.0.

Open the project in Android Studio and let Gradle sync, or set
`ANDROID_HOME` to your SDK and run:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

On Windows use `gradlew.bat` in place of `./gradlew`. The included wrapper
uses Gradle 8.13. The first build needs Internet access to download dependencies;
the installed app itself works offline.

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. Install it with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Release builds

Debug APKs are for testing. The GitHub Actions workflow also builds an
**unsigned release APK**, available as the `KittyPrint-release-unsigned`
artifact. An unsigned APK cannot be installed; sign it with your own release
key before uploading it to GitHub Releases.

To create a signed release build locally, open the project in Android Studio
and use **Build → Generate Signed Bundle / APK → APK**, choose or create your
release keystore, then select the release variant. Keep your keystore and
passwords outside the repository, with a secure backup.

Alternatively, build an unsigned release from the command line:

```bash
./gradlew :app:assembleRelease
```

Sign `app/build/outputs/apk/release/app-release-unsigned.apk` with the Android
SDK's `apksigner` and your own release keystore.

Android requires the same signing certificate for updates. Switching from a
debug-signed APK to the first release-signed APK requires uninstalling the
debug version first, which removes its local projects, printer profiles and
settings. Export any profiles you want to keep before uninstalling. Do not
publish private signing keys or passwords.

## Where things are

```text
app/src/main/java/com/kittyprint/app/
  MainActivity.kt    Navigation, editors, settings and diagnostics
  CanvasEditor.kt    Continuous paper editor and image controls
  RollLayout.kt      Layout geometry and raster compositing
  Render.kt          Text, bitmap, PDF and barcode rendering
  Protocol.kt        Raster encoding, dithering and printer commands
  BlePrinter.kt      Bluetooth discovery, connection and transmission
  Store.kt           Preferences, profiles, projects and history
  PrinterProfile.kt  Portable printer settings and profile file format
  PrinterProfiles.kt Profile management screen and document import/export
app/src/test/        Protocol and layout unit tests
app/src/main/res/    App icon and Android resources
```

- [Printer protocol](docs/PROTOCOL.md)
- [Printer profile format](docs/PRINTER_PROFILES.md)
- [Third-party notices](docs/NOTICE.md)

## Licence

KittyPrint is licensed under the GNU General Public License version 3, or (at
your option) any later version. See [LICENSE](LICENSE). Third-party dependencies
have their own licence terms; see the [third-party notices](docs/NOTICE.md).

## Developer note

This project was developed with assistance from AI language models. Some source code was generated or refined using AI, with generated code reviewed, modified, and integrated by the project author where appropriate.
