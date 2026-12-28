# urfprint — a minimal Android Print Service for Apple‑Raster (`image/urf`) printers

Android's built‑in `Default Print Service` only sends **PDF, PCLm or PWG‑Raster**. Many older /
AirPrint‑era printers advertise only **Apple Raster (`image/urf`)** (plus JPEG and their native
PDLs), so Android rejects them as “not compatible” even though they work from Linux/macOS.

This project makes them work: it receives the PDF Android gives a print service, rasterizes it
with the platform `PdfRenderer`, encodes the pages as **UNIRAST/URF**, and submits them with
IPP `Print-Job` (`document-format=image/urf`).

Known targets: **Samsung ML‑1865W** (`image/urf`, `application/vnd.hp-PCL`) and
**Epson XP‑205** (`image/urf`, `urf-supported=…SRGB24,W8,RS360…`).

## Layout

```
urfprint/
├── core/      pure‑JVM Kotlin: URF encoder + decoder, PackBits line codec,
│              PWG reader (validation), IPP request builder/response parser
├── cli/       dev tooling: pnm2urf, urf2pnm, pwg2urf, pdf2urf, info, selftest
├── android/   Android Print Service plugin (needs the Android SDK to build)
├── testdata/  generated test PDFs + reference rasters (mutool)
└── research/  URF format references used while implementing
```

## Status

* **Core: implemented and tested.** 19 unit tests pass, including a round‑trip over random,
  gradient, checkerboard, text‑like, multi‑page and RGB/gray rasters, plus byte‑level PackBits
  assertions and IPP encode/decode.
* **Codec cross‑checked against a real renderer.** `mutool draw -F pwg` output (which shares
  URF's line encoding) decodes correctly, and PDF → URF → PNM round‑trips **pixel‑identically**
  to mutool's own render.
* **Android plugin: scaffolded** (service, mDNS + manual discovery, PdfRenderer rasterizer,
  streaming IPP client, test page). Not yet built on device.

## Build & test (host)

```sh
gradle :core:test                 # unit tests
gradle :cli:installDist           # produces cli/build/install/cli/bin/cli

CLI=cli/build/install/cli/bin/cli
$CLI pdf2urf --out out.urf --dpi 360 --gray testdata/text_a4.pdf
$CLI info out.urf
$CLI urf2pnm --out-prefix rt out.urf
$CLI selftest testdata/refs/text_a4-1.pgm      # encode+decode, assert pixel-identical
```

Reference rasters are produced with mutool:

```sh
mutool draw -q -r 360 -c gray -F pnm -o testdata/refs/text_a4-%d.pgm testdata/text_a4.pdf
mutool draw -q -r 360 -c gray -F pwg -o testdata/refs/text_a4.pwg     testdata/text_a4.pdf
```

## Build the Android app

Needs Android SDK + `ANDROID_HOME`; the `android/` module reuses `core/` sources directly
(`sourceSets` points at `../../core/src/main/kotlin`), so there is no publishing step.

```sh
cd android
gradle :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Then: *Settings → Printing → URF Print* → add the printer’s IP (e.g. `192.168.1.39`), or let
mDNS find it. Use **Print test page** to validate, then print from any app.

## URF format (as implemented)

```
file:  "UNIRAST\0" (8) | page_count u32be
page:  bpp u8 | colorspace u8 | duplex u8 | quality u8 | unknown0 u32 | unknown1 u32
       | width u32 | height u32 | dpi u32 | unknown2 u32 | unknown3 u32
line:  line_repeat u8  (this encoded line covers line_repeat+1 output rows)
       PackBits:  0x80 -> fill rest of line white
                  0x00..0x7F -> repeat next pixel (n+1) times
                  0x81..0xFF -> copy next (257-n) pixels verbatim
```

Colour space: `24 bpp -> 1 (RGB)`, `8 bpp -> 2 (gray)`. Pixel bytes are written as produced
(R,G,B); if a printer shows swapped colours, flip to BGR in `Rasterizer.toRaster`.

## Open items / next steps

1. Build and run `android/` on device; validate the first page on the Epson, then the Samsung.
2. Confirm URF byte order (RGB vs BGR) and the `quality` header byte on real hardware.
3. Map more `PrintAttributes` (media keyword, duplex, orientation, copies) to IPP.
4. Add the **PCL5e** fallback path for the Samsung (`application/vnd.hp-PCL`, or raw :9100).
5. Optional: render in bands to cut peak memory below the current full‑page ARGB_8888 bitmap.
6. Replace `PdfRenderer` with an NDK backend (MuPDF/`pdfium`) only if fidelity demands it.
