# PlayIntegrityFork device profiles

Ready-made device profiles for `megler.IntegrityProfile` (the PlayIntegrityFork port;
see `docs/DROIDGUARD-PROGRESS.md`). They set the device identity a client presents to
Google Play services' integrity checks: `Build.*` fields and the matching `ro.*`
properties, for the whole process GMS runs in.

These are **templates, opt-in, and applied per app**. Nothing here is shipped active or
loaded by default: `IntegrityProfile` only does anything when one of these files is
present in a client's own data directory. And only a build made with
`MEGLER_INTEGRITY_TOOLS=1` has `IntegrityProfile` and carries this folder: default builds,
Megler's releases among them, have neither.

## How to use

Copy one profile into the client app's data directory as `pif.json` (the names
`IntegrityProfile` looks for, first found: `custom.pif.prop`, `custom.pif.json`,
`pif.prop`, `pif.json`). It takes effect at that app's next start. For the Play
Integrity API Checker, that is the Checker's own data folder -- the same place its
`flags` folder lives. Remove the file to go back to Megler's default identity.

Modes default to on (`spoofBuild=1`, `spoofProps=1`, `spoofProvider=1`); add a line to
turn one off, e.g. `spoofProvider=0` when combining with external-keybox testing. The
Play Store-specific and signature spoof modes are not implemented and are rejected.

## What each tier needs

- **BASIC** (`MEETS_BASIC_INTEGRITY`): a plausible genuine device profile plus a healthy
  Play services check-in (an Android ID). Any profile here will do; the fingerprint does
  not have to be currently certified. If BASIC still fails with a profile applied, the
  cause is almost always the check-in, not the profile.
- **DEVICE** (`MEETS_DEVICE_INTEGRITY`): additionally the fingerprint must belong to a
  device **Google currently certifies**. The values below are well-formed templates and
  age out of the certified set; refresh the `FINGERPRINT`/`SECURITY_PATCH`/build id of an
  arm64 profile from a current PlayIntegrityFork device list before relying on DEVICE.
- **STRONG** (`MEETS_STRONG_INTEGRITY`): a hardware-backed key attestation (a keybox);
  not reachable from a profile. See `megler.KeyboxAttestation` and
  `docs/DROIDGUARD-PROGRESS.md`. These profiles do not attempt it.

## The profiles

| File | ABI class | Android | Reaches |
|------|-----------|---------|---------|
| `pixel-8-arm64.json` | arm64 (abilist carries arm64-v8a) | 14 | BASIC; DEVICE while the build is certified |
| `galaxy-s23-arm64.json` | arm64 | 14 | BASIC; DEVICE while the build is certified |
| `redmi-6a-arm32.json` | arm32 only (armeabi-v7a) | 9 | BASIC |
| `galaxy-j2-core-arm32.json` | arm32 only (armeabi-v7a) | 8.1 | BASIC |

The arm64 profiles present a 64-bit device: Megler runs the app's 32-bit code, but a
32-bit process on a 64-bit device genuinely reports arm64-v8a in its abilist, which these
set through the `ro.product.cpu.abilist*` properties. (`Build.SUPPORTED_ABIS` itself stays
what `megler.Abis` makes of the real process and is not changed by a profile.)

The arm32 profiles are the honest match for Megler's own 32-bit nature, but no device
Google certifies today is 32-bit-only, so they reach only BASIC -- and they lower the
reported Android version to the device's real era (SDK 27/28), which GMS sees too; if
check-in misbehaves under one, prefer an arm64 profile. They are templates for testing
32-bit presentation, not for DEVICE.
