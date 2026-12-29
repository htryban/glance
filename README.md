# Trydent Glance

A Pixel-style home screen widget for Motorola phones: a large clock, the date and weather, and whatever
comes next. It is also an LSPosed module for Moto's launcher, which gives the widget its fonts, the
frosted glass and the live bar.

![Trydent Glance at three sizes, with example data](docs/preview.png)

## What it does

- **One bar with what matters now.** Date and weather are always there; the third spot shows the most
  pressing thing: an event within the hour, a delivery due soon, rain or snow, the next event or the alarm.
- **Bubbles for the rest.** Tap the weather for the forecast, the date for today and tomorrow, or a bubble
  for its details. Tap again, or hold, to open the app behind it.
- **Moto or Pixel digits.** The clock uses Motorola's own rounded clock digits, in the style of the razr
  logo, or Google Sans Flex (Clock font in the settings).
- **Deliveries and trips** (optional) from the notifications of mail, shopping, shipping, ride and airline
  apps.
- **Settings:** which calendars, how far ahead, alarm, rain, text size, color, temperature unit and the
  weather app.

### Without the module

The widget works without LSPosed, but plainer: Roboto Flex instead of the fonts above, no blur, and a bar
that doesn't open; a tap goes straight to the app.

## Privacy

Calendar entries and notification lines stay on the phone. The only thing sent out is your approximate
location, rounded to two decimals (about 1 km), to [Open-Meteo](https://open-meteo.com) for the forecast.
Calendar, location and notification access are each optional; without one, that part is left out.

## Requirements

- Android 14 or newer
- For the module: a rooted Motorola phone with LSPosed (libxposed API 102) and Moto's launcher
- Tested on a motorola razr fold 2026, Android 16

## Install

1. Install the APK and open **Trydent Glance**.
2. Tap **Add to home screen**, and allow the access you want.
3. In LSPosed, enable **Trydent Glance** with the **Moto launcher** (`com.motorola.launcher3`) scope.
4. Force stop the launcher, or reboot. Do this after every update too.

The module's messages are in LSPosed's log, tag `Glance`.

## Building

No Gradle: `./build.sh` (JDK 17+, `aapt2`, `d8`, `zipalign`, `apksigner`; paths and the signing key are
set at the top of the script) writes `build/Glance.apk`.

## License

Copyright (C) 2026 Henry Tryban

Trydent Glance is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License, version 3](LICENSE). Anyone who shares this app or a version of it must
share its full source under the same license.

The LSPosed API sources in `app/libxposed-api` are from [libxposed](https://github.com/libxposed/api),
under Apache 2.0 (see the LICENSE file there). `app/assets/clock.ttf` is a subset of Google Sans Flex,
under the SIL Open Font License (see `app/assets/OFL.txt`). Several icons are based on Google's Material
icons, under Apache 2.0. Motorola's font is read from the phone and not included. Weather data by
[Open-Meteo.com](https://open-meteo.com), CC BY 4.0.

Not affiliated with Google or Motorola. Pixel is a trademark of Google LLC.

### Name and icon

The license covers the code, not the Trydent Glance name or icon. If you publish a modified version, give
it a different name, icon and app ID so it isn't mistaken for this app.
