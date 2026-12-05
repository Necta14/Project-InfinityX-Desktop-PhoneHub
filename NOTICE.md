# Notice

Phone Hub is a **modified version of KDE Connect**. It is built from two upstream KDE projects:

| Part | Upstream project | Base | Licence |
| --- | --- | --- | --- |
| `desktop/` | [kdeconnect-kde](https://invent.kde.org/network/kdeconnect-kde) | tag v26.08.3, commit `69ecd8e5cb07b37d49d696419049f3962d918057` | GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL |
| `android/` | [kdeconnect-android](https://invent.kde.org/network/kdeconnect-android) | master (v1.37.3), commit `6a6f7cd6cf7b3d576f653b3cfeba6eaad438faaa` | GPL (v2 and v3) |

Phone Hub as a whole is distributed under the **GNU General Public License, version 3 only** (see `LICENSE`).
The upstream licence texts and per-file SPDX headers are kept in `desktop/LICENSES/` and `android/LICENSES/`.
New files written for this fork carry the same SPDX licence expression as the upstream files they live next to.

## What this fork changes or adds

Android app (`android/`):

- New package `org.kde.kdeconnect.phonehub`:
  - `PhoneFtpService` (and the `PhoneFtp` server): the phone's storage as an FTP server on 127.0.0.1, reached by the laptop through `adb forward`.
  - `LaptopAudioService`: plays the laptop's sound (raw PCM) on the phone, received through `adb reverse`.
  - `DisplayActivity`: shows the laptop's second screen (HEVC stream) on the phone and sends touches back.
  - `AppsExporter` / `AppsExportReceiver`: exports the launcher apps (labels, packages, icons) so the laptop can open them in their own windows.
- New plugin `RemoteLockPlugin`: lock the laptop from the phone.
- New Compose home screen `PhoneHubDeviceScreen` for a paired computer (hero card, status, quick actions, files tile).
- `KdeTheme`: Material 3 Expressive theme with dynamic (wallpaper) colours.
- Own application id `ro.necta.phonehub` (installs next to stock KDE Connect), app name "Phone Hub", minSdk 24, signing configuration read from the environment, new manifest entries and strings.

Desktop daemon (`desktop/`):

- `desktop/daemon/phonehub.service.in` and the `PHONEHUB_SYSTEMD` CMake option: the daemon runs as a systemd `--user` service (D-Bus activated) instead of XDG autostart.

Packaging and project files:

- `packaging/arch/` (PKGBUILD and install script) and `packaging/desktop/` (desktop entry and icon for the Phone Hub window).
- `.github/workflows/android.yml`: CI build of the APK.
- Upstream GitLab CI files, merge request templates and private notes were removed.

The upstream `desktop/` tree is otherwise kept as imported; the exact differences can be listed by comparing it with the upstream commits above.

## Trademarks and affiliation

"KDE", "KDE Connect" and the KDE artwork (names, logos, icons) remain the property of KDE e.V. and the KDE community.
This fork is not affiliated with, endorsed by, or supported by KDE.

Phone Hub is part of the unofficial Project InfinityX Desktop project (https://github.com/Necta14/Project-InfinityX-Desktop).
It is not affiliated with the Project Infinity X ROM team.
