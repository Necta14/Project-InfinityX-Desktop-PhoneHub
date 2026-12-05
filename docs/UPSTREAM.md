# Upstream bases (imported on 2026-11-25)

- `desktop/` = kdeconnect-kde tag v26.08.3, commit 69ecd8e5cb07b37d49d696419049f3962d918057 (https://invent.kde.org/network/kdeconnect-kde)
- `android/` = kdeconnect-android master (= v1.37.3), commit 6a6f7cd6cf7b3d576f653b3cfeba6eaad438faaa (https://invent.kde.org/network/kdeconnect-android)

Both were imported without history (`clone --depth 1`). To pull in upstream changes, take the `git diff` between two upstream tags and apply it here with `git apply -3`.

Licences: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL (desktop), GPL (android). See `NOTICE.md`.
