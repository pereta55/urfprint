> [!WARNING]
> Code here is AI-generated, but it was tested and it works properly

# urfprint — a minimal Android Print Service for Apple‑Raster (`image/urf`) printers

Android's built‑in `Default Print Service` only sends **PDF, PCLm or PWG‑Raster**. Many older /
AirPrint‑era printers advertise only **Apple Raster (`image/urf`)** (plus JPEG and their native
PDLs), so Android rejects them as “not compatible” even though they work from Linux/macOS.

This project makes them work: it receives the PDF Android gives a print service, rasterizes it
with the platform `PdfRenderer`, encodes the pages as **UNIRAST/URF**, and submits them with
IPP `Print-Job` (`document-format=image/urf`).

Tested printers: 
- **Samsung ML‑1865W** (`image/urf`, `application/vnd.hp-PCL`)

## Layout

```
urfprint/
├── core/      pure‑JVM Kotlin: URF encoder + decoder, PackBits line codec, PWG reader
│              (validation), IPP request builder/response parser, printer capabilities
├── cli/       dev tooling: pnm2urf, urf2pnm, pwg2urf, pdf2urf, info, selftest
├── android/   Android Print Service plugin (needs the Android SDK to build)
└── testdata/  generated test PDFs + reference rasters (mutool)
```

## Status

* Prints on a real printer.
* Tested on Android 15 and 16 emulators, from the system print dialog, against CUPS' `ippeveprinter` and
  an imitation of the Samsung: colour and mono, landscape, copies, multi‑page, busy printer,
  cancelling, lost connection, mDNS discovery. CUPS' raster library reads the output.

What it does:

* Printers are found with mDNS (`_ipp._tcp`) or added by address. Only those that accept `image/urf`
  are offered. A printer found in both ways is listed once, and is always addressed at the path that
  it declares (`printer-uri-supported`): some answer queries on other paths too.
* Paper sizes, colour, resolution (at most 600 dpi) and margins come from the printer.
* Pages are fitted to the paper; landscape pages are turned. They are rendered in bands, so that
  600 dpi doesn't need hundreds of MB.
* Copies are repeated in the document, as `copies` support varies between printers.
* The notification follows the job until the last page is printed, and tells what the printer needs:
  paper, toner, a closed cover. The job goes on by itself once that's solved.
* Cancelling works at any time: the printer is asked to drop the job, even if it's already printing.
* *More options* in the print dialog has the paper type and borderless printing, if the printer
  offers them. Borderless enlarges the page until its margins fall outside the paper.
* If the printer is busy, the job is retried every 10 seconds for 5 minutes. If it stops answering
  while receiving a job, the job fails after 2 minutes. If it was waiting for something, like paper,
  and can't be reached any more, the job fails after an hour.

Not supported: two‑sided printing, TLS (`ipps://`), printer authentication. There's no setting for the
quality, because both known printers offer only the normal one.

The printer's problems, cancelling and *More options* have only been tested with imitations of the
printers. The Epson XP‑205 hasn't been tried.

## Build & test (host)

```sh
./gradlew :core:test              # unit tests
./gradlew :cli:installDist        # produces cli/build/install/cli/bin/cli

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

## Install

Download the APK from the [latest release](https://github.com/pereta55/urfprint/releases/latest) and open
it on the phone (Android 7 or later). Then open *URF Print* and add the printer's IP address, or let
the print dialog find it.

Releases are built and signed by [GitHub Actions](.github/workflows/release.yml) from the code of their
tag. To check that an APK really comes from there, with the [GitHub CLI](https://cli.github.com):

```sh
gh attestation verify urfprint-*.apk --repo pereta55/urfprint
```

All releases are signed with the same key. Its certificate has this SHA‑256 fingerprint
(`apksigner verify --print-certs`):

```
c7d6eeee6021bed1dbdbf9c6ee178e90502dba5029f0f4ad27739837569504ea
```

## Build the Android app

Needs the Android SDK and `ANDROID_HOME`. The `android/` module compiles the `core/` sources directly,
so there is no publishing step.

```sh
./gradlew -p android :app:assembleLocal
adb install android/app/build/outputs/apk/local/app-local.apk
```

This is the `local` variant, *URF Print (local)*: it has its own application id, so it can be installed
next to the released one. To sign it, create `android/key.properties` (ignored by git) with `storeFile`,
`storePassword`, `keyAlias` and `keyPassword`. Without it the APK is unsigned.

Then open *URF Print*, add the printer's IP (e.g. `192.168.1.39`) and use **Print test page**. After
that it's available in the print dialog of any app.

## URF format (as implemented)

```
file:  "UNIRAST\0" (8) | page_count u32be
page:  bpp u8 | colorspace u8 | duplex u8 | quality u8 | media_type u8 | media_position u8
       | reserved (6) | width u32 | height u32 | dpi u32 | reserved (8)
line:  line_repeat u8  (this encoded line covers line_repeat+1 output rows)
       PackBits:  0x80 -> fill rest of line white
                  0x00..0x7F -> repeat next pixel (n+1) times
                  0x81..0xFF -> copy next (257-n) pixels verbatim
```

* Colour space: 0 = sGray (`W8`), 1 = sRGB (`SRGB24`), 2 = CIELab, 3 = AdobeRGB, 4 = W, 5 = RGB,
  6 = CMYK. Some reverse‑engineered descriptions say 2 is gray: CUPS refuses such files.
* Duplex: 1 = one‑sided, 2 = short edge, 3 = long edge. Quality: 3 = draft, 4 = normal, 5 = high.
* Colour pixels are R, G, B.

The reference for the header is `cups/raster-stream.c` in [CUPS](https://github.com/OpenPrinting/cups).
See also [unirast](https://github.com/AlanQuatermain/unirast),
[urftopdf](https://github.com/superna9999/urftopdf), [go-unirast](https://github.com/yakiroren/go-unirast)
and [urf2image](https://github.com/mbevand/urf2image).

## Missing

- IPP encryption (probably useless)
- Two‑sided printing, for printers that have it (`DM1`…`DM4` in `urf-supported`).

## License

Copyright (C) 2026 pereta55

This program is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License](LICENSE) as published by the Free Software Foundation, either version 3
of the License, or (at your option) any later version. It comes without any warranty.

The URF format was learned from the projects listed above, among them urftopdf (GPLv3 or later) and
CUPS (Apache 2.0). The app uses AndroidX, Kotlin coroutines and OkHttp, all under the Apache
License 2.0.
