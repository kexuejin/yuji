# Tracks of Yu · 禹迹

**Watch the changing shape of China on your phone, year by year.** An offline historical atlas with a timeline: drag the years, the territory changes; tap any place to read its history.

[中文](README.md) · [Changelog](CHANGELOG.md) · [Docs](docs/README.md)

[![ci](https://github.com/kexuejin/yuji/actions/workflows/ci.yml/badge.svg)](https://github.com/kexuejin/yuji/actions/workflows/ci.yml)
[![license: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)

![Year view: 403 BC, early Warring States](docs/screenshots/map.webp)

## Features

- **Year view** — 214 territory snapshots spanning 403 BC to 1948; drag the timeline or pinch the map. Cities, passes, landmarks and layers toggle independently.
- **People** — find historical figures by year, see where they were and what they did.
- **Places** — turn "which place, which year" into a geography quiz, with the event and its source revealed afterwards.
- **Guqin & Settings** — five public-domain guqin recordings downloaded on demand; language switching, data version, license attribution, and bring-your-own AI key.
- **Offline** — data ships with the app; only the full data bundle and audio are fetched on demand.
- **Deep links** — `yuji://atlas?lon=116.4&lat=39.9&year=1000` works on both platforms.
- **Data packs** — content / geometry / translation / errata packs scoped by dynasty, year and dimension, with explicit merge rules.
- **BYO-key AI** — with an OpenAI-compatible key, ask questions in natural language; every claim must cite a local event, person or place. All features work without a key.

## Build

Requirements: JDK 21, Android SDK 36, Xcode 26+ (iOS).

```bash
git clone https://github.com/kexuejin/yuji && cd yuji
./gradlew :androidApp:installDebug      # Android
open iosApp/Yuji.xcodeproj              # iOS
```

The base data (214 shards, 7 layers, texts) is committed, so a fresh clone builds without extra downloads. The 49 MB monolith and the audio are fetched by `scripts/fetch-atlas.sh` or on demand inside the app.

## Architecture

Compose Multiplatform (Android / iOS / JVM targets). `AtlasRepository` reads through an `AssetSource` abstraction (external directory first, bundled resources as fallback); the map, timeline and quiz engines are plain Kotlin with unit tests; the AI layer exposes five read-only tools and requires citations.

See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for requirements, contracts and acceptance gates.

## Name

*Yuji* (禹迹, "tracks of Yu") comes from the legend of the Great Yu, who surveyed the land and divided it into the Nine Provinces. The *Yu Gong* chapter of the *Book of Documents* opens with Yu "laying out the land, following the mountains and cutting the trees, and determining the high mountains and great rivers"; the *Zuo Zhuan* (Duke Xiang, 4th year) quotes "vast are the tracks of Yu, drawn as the Nine Provinces." The Southern Song *Map of the Tracks of Yu* (1136, now in the Xi'an Beilin), drawn on a *jili huafang* grid, is one of the earliest surviving Chinese stone maps.

So the name points at the three things this project does: territory, chronology, and journeys. The vermilion grid in the app icon is that same *jili huafang* grid.

## License

Code and self-produced data: GPL-3.0. Territory and event data derive from [DeanChensj/jiangshan-map](https://github.com/DeanChensj/jiangshan-map); see [NOTICE](NOTICE) and [DATA_PROVENANCE.md](DATA_PROVENANCE.md). The upstream prefecture layer (CHGIS) and modern province boundaries (DataV) cannot be redistributed and are stripped during cleaning.

This is an unofficial derivative work, not affiliated with the upstream project.
