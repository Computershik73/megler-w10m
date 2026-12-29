# The world's time zones, 2026f

Made by `tools/make-timezones.py data`, for the Android root (`tools/dvm-android-root.sh`), which put Android 9's own of 2018 there.

- `tzdata`: the tz database 2026f (https://www.iana.org/time-zones, public domain), 597 zones compiled by zic and laid out as Android's.
- `metaZones.res`, `timezoneTypes.res`, `windowsZones.res`, `zoneinfo64.res`: the same for ICU, unicode-org/icu-data, `tzdata/icunew/2026f/44/le`
  (Unicode License v3, https://www.unicode.org/license.txt); put in ICU's own data by `tools/make-timezones.py icu`.
- `tzlookup.xml`: which zones a country has, AOSP's (system/timezone, of 2025c; Apache License 2.0).

A new version comes out some times a year: get the two folders the tool's head names, run it, and commit what it made.
