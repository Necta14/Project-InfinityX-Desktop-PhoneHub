# Phone Hub

Phone Hub is a fork of [KDE Connect](https://kdeconnect.kde.org/) (Android app and Linux desktop daemon) that turns the phone into a part of the laptop desktop: notifications, files, sound, a second screen and the phone's apps in their own windows.

It is the phone side of the **Project InfinityX Desktop** shell. The desktop user interface is the Phone Hub window of that shell
(https://github.com/Necta14/Project-InfinityX-Desktop); this repository contains the Android app and the desktop daemon it talks to.
Phone Hub is unofficial and not affiliated with KDE or with the Project Infinity X ROM team (see `NOTICE.md`).

## What it adds on top of KDE Connect

Everything KDE Connect does (pairing, notifications, clipboard, file sharing, remote input, ...) is still there. On top of that:

- **Files on the laptop**: the phone's storage is served as an FTP server bound to 127.0.0.1 and reached through `adb forward`, so the laptop's file manager can browse it without opening any network port.
- **Laptop sound on the phone**: the laptop streams raw PCM (48 kHz, 16-bit, stereo) to the phone through `adb reverse`; useful for Bluetooth headphones paired with the phone.
- **Phone as a second screen**: the laptop sends an HEVC stream over `adb reverse`, the phone shows it and sends touch events back.
- **Cast My Apps**: the phone exports its launcher apps (label, package, icon) so the laptop can list them and open each in its own window (scrcpy virtual display).
- **Lock the laptop from the phone** (a plugin talking to the desktop `lockdevice` plugin).
- **Material 3 Expressive UI** on Android with dynamic wallpaper colours, and a Phone Hub home screen with status and quick actions.
- **Desktop daemon as a systemd user service** (`phonehub.service`), D-Bus activated.

## Parts

| Folder | What it is | Upstream base |
| --- | --- | --- |
| `android/` | The Android app (`ro.necta.phonehub`, installs next to stock KDE Connect) | kdeconnect-android v1.37.3 |
| `desktop/` | The KDE Connect daemon and tools for Linux | kdeconnect-kde v26.08.3 |
| `packaging/` | Arch Linux PKGBUILD, desktop entry, icon | - |
| `docs/UPSTREAM.md` | Exact upstream commits and how to merge from upstream | - |

## Requirements

Only what the source shows:

- Pairing and the regular KDE Connect features need both devices on the same network, as in KDE Connect.
- The Phone Hub services of the app (`PhoneFtpService`, `LaptopAudioService`, `DisplayActivity`, the apps exporter) are protected by `android.permission.DUMP`, so only the ADB shell or the system can start them. They need **ADB** (USB or Wi-Fi ADB) with debugging enabled on the phone and `adb` on the laptop. The source does not require root.
- The laptop side of these features (starting the services, `adb forward`/`reverse`, `scrcpy`, the window) is driven by the scripts of the Project InfinityX Desktop shell. The PKGBUILD therefore depends on `android-tools` and `scrcpy`.
- Android 7.0 or newer (minSdk 24). The Material 3 expressive theme uses dynamic colours where the system provides them.
- Desktop: Qt 6, KDE Frameworks 6 and the other libraries listed in `packaging/arch/PKGBUILD`; systemd for the user service (optional, see below).

## Get the Android app

Download the latest `PhoneHub-<version>.apk` from the [Releases page](https://github.com/Necta14/Project-InfinityX-Desktop-PhoneHub/releases) and install it on the phone. It installs next to the stock KDE Connect app and is signed with the project's release key; the SHA-256 of each file is in its release notes.

## Build the Android app

JDK 21 is what CI uses (the code targets Java 11). No Android Studio is needed; the Gradle wrapper downloads Gradle.

```sh
cd android
./gradlew assembleDebug
```

The debug APK is in `android/build/outputs/apk/debug/`. It is signed with the public debug key in `android/debug.keystore` (a well-known key; do not use it to distribute releases).

A release build needs your own keystore, passed through the environment:

```sh
export PHONEHUB_KEYSTORE_FILE=/path/to/your.jks
export PHONEHUB_KEYSTORE_PASSWORD=...
export PHONEHUB_KEY_PASSWORD=...   # optional, defaults to the keystore password
export PHONEHUB_KEY_ALIAS=...      # optional, defaults to "phonehub"
cd android && ./gradlew assembleRelease
```

Never commit a keystore (`.gitignore` already excludes `*.keystore`, `*.jks`, `*.pem` and `.env*`).

### GitHub Actions

`.github/workflows/android.yml` builds the APK on every push to `main` that touches `android/` (and on manual dispatch) and uploads it as the `phonehub-apk` artifact (kept 14 days).

- With the repository secrets `PHONEHUB_KEYSTORE_B64` (the keystore file, base64-encoded) and `PHONEHUB_KEYSTORE_PASSWORD`, it builds a signed **release** APK.
- Without them (for example in a fork), it builds a **debug** APK instead, so the workflow still succeeds.
- Pushing a version tag (`v1.37.3`, ...) also publishes the signed APK as a GitHub release. Without the signing secrets the release step fails on purpose: a debug-signed APK is never published.

## Build and install the desktop daemon

On Arch Linux, use the PKGBUILD (it builds from this repository):

```sh
cd packaging/arch
makepkg -f
sudo pacman -U phonehub-*.pkg.tar.zst
systemctl --user daemon-reload
systemctl --user enable --now phonehub.service
```

The package provides and conflicts with `kdeconnect`. KDE Connect needs ports 1714-1764 (TCP and UDP) open in the firewall.

On other distributions, build `desktop/` with CMake (install the Qt 6 / KF6 development packages listed in the PKGBUILD first):

```sh
cmake -B build -S desktop -G Ninja -DCMAKE_BUILD_TYPE=RelWithDebInfo -DCMAKE_INSTALL_PREFIX=/usr -DBUILD_TESTING=OFF -DPHONEHUB_SYSTEMD=ON
cmake --build build
sudo cmake --install build
```

`-DPHONEHUB_SYSTEMD=OFF` keeps the upstream XDG autostart instead of the `phonehub.service` user unit.

`packaging/desktop/` holds the desktop entry and icon of the Phone Hub window; the window itself comes from the Project InfinityX Desktop shell.

## Language

The app's interface follows the phone's language. The fork's own screens are translated into English, Romanian, German, Spanish and Russian; the rest comes from upstream KDE Connect's translations. A few labels in the fork's newest screens are still English-only literals. Source, comments and docs are English.
Translations inherited from KDE Connect (`android/src/main/res/values-*/`, `desktop/po/`, ...) are left as upstream has them.

## Licence and credits

Phone Hub is licensed under the GNU General Public License v3.0 only (`LICENSE`); upstream code keeps its original licences (see `NOTICE.md`).

Phone Hub is built on the work of the KDE Connect developers and translators (https://kdeconnect.kde.org/). "KDE" and "KDE Connect" belong to KDE.
