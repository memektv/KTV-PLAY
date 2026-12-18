# KTV PLAY

Odtwarzacz telewizji na żywo dla Android TV / Google TV, przede wszystkim **klient Enigma2** (OpenWebif):
bukiety, pikony, EPG, napisy DVB i z telegazety, wybór ścieżki dźwięku, dopasowanie odświeżania
ekranu (50 Hz) i własny dekoder programowy dla obrazu z przeplotem i MPEG-2.
Dodatkowo: TVHeadend oraz listy IPTV (M3U, Xtream Codes) z EPG XMLTV.

Aplikacja nie zawiera żadnych adresów, haseł ani przykładowych list. Nie wysyła nigdzie żadnych danych:
łączy się tylko z Twoimi serwerami (dekoder, TVHeadend, IPTV) i z GitHubem, żeby sprawdzić, czy jest nowa wersja.

## Instalacja i aktualizacje

- Plik APK z zakładki **Releases** tego repozytorium (na Android TV np. przez aplikację Downloader).
  Wymagany Android 7.0 lub nowszy.
- Przy starcie aplikacja sprawdza na GitHubie, czy jest nowsza wersja, i proponuje **Zainstaluj / Anuluj**.
  Każda wersja to pełny plik, więc instaluje się na dowolnej starszej (ustawienia zostają).
  Ręcznie: Ustawienia → Sprawdź aktualizacje.
- Pobieraj KTV PLAY tylko stąd.

## Budowanie

- Android Studio / Android SDK, NDK 28.2, JDK 17.
- `./gradlew assembleRelease` (Windows: `gradlew.bat assembleRelease`).
- Biblioteki FFmpeg dla dekodera obrazu są już w `app/src/main/cpp/ffmpeg/`;
  jak je zbudować od nowa: `tools/build_ffmpeg.sh`.
- Wersja debug (`assembleDebug`) ma dziennik testowy; wersja release go nie ma.

## Licencja

Copyright © 2026 me me

KTV PLAY: **GNU General Public License v3.0** – plik `LICENSE`.
Użyte biblioteki i ich licencje: `THIRD_PARTY_NOTICES.md`.

Ten program jest rozpowszechniany BEZ JAKIEJKOLWIEK GWARANCJI.
