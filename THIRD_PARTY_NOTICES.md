# Licencje użytych bibliotek / Third-party notices

KTV PLAY, © 2026 me me, jest udostępniany na licencji **GNU General Public License v3.0** (plik `LICENSE`).
Aplikacja zawiera poniższe biblioteki innych autorów, każdą na jej własnej licencji.

| Biblioteka | Do czego | Licencja |
|---|---|---|
| [AndroidX Media3](https://github.com/androidx/media) 1.9.0 (exoplayer, ui, hls, dash, rtsp, container, decoder) – Google / The Android Open Source Project | odtwarzacz | Apache License 2.0 (`licenses/Apache-2.0.txt`) |
| [AndroidX RecyclerView](https://developer.android.com/jetpack/androidx/releases/recyclerview) 1.4.0 – Google / The Android Open Source Project | listy | Apache License 2.0 (`licenses/Apache-2.0.txt`) |
| [FFmpeg](https://ffmpeg.org) n7.1.1 – the FFmpeg developers | dekoder obrazu (H.264, HEVC, MPEG-2) | GNU LGPL 2.1 or later (`licenses/LGPL-2.1.txt`) |
| [media3-ffmpeg-decoder](https://github.com/jellyfin/jellyfin-androidx-media) 1.9.0+1 – Jellyfin (zawiera FFmpeg) | dekoder dźwięku (MP2, AC-3, E-AC-3, AAC…) | GNU GPL v3.0 (`LICENSE`) |

## FFmpeg w dekoderze obrazu

- Źródło: niezmienione FFmpeg **n7.1.1** – https://ffmpeg.org/releases/ffmpeg-7.1.1.tar.xz
  (tag `n7.1.1`, commit `db69d06eeeab4f46da15030a80d539efb4503ca8`).
- Zbudowane bez `--enable-gpl` i `--enable-nonfree`, tylko dekodery `h264`, `hevc`, `mpeg2video`.
  Dokładne opcje: `tools/build_ffmpeg.sh`.
- Gotowe biblioteki statyczne: `app/src/main/cpp/ffmpeg/<ABI>/`; łączy je z aplikacją
  `app/src/main/cpp/kamvideo.c` (`app/src/main/cpp/CMakeLists.txt`).
- FFmpeg is a trademark of Fabrice Bellard, originator of the FFmpeg project.

## Apache License 2.0

Media3 i RecyclerView: Copyright (C) The Android Open Source Project.
Licensed under the Apache License, Version 2.0 (`licenses/Apache-2.0.txt`).
Distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND.
