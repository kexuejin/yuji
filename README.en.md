# Tracks of Yu · 禹迹

**Slide a finger across 2,400 years and watch empires rise, fracture, and redraw over mountains and rivers.** An offline Chinese historical atlas with no account and no network required — pocket-sized on your phone, and a full reading desk on your tablet.

[中文](README.md) · [Changelog](CHANGELOG.md) · [Docs](docs/README.md) · [Pack Protocol](docs/PACK_PROTOCOL.md)

[![ci](https://github.com/kexuejin/yuji/actions/workflows/ci.yml/badge.svg)](https://github.com/kexuejin/yuji/actions/workflows/ci.yml)
[![license: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)
[![platforms](https://img.shields.io/badge/Android%208.0%2B%20%C2%B7%20iOS%2015%2B-lightgrey.svg)](#install--build)

| High Tang Atlas & Relief | Dual-Journey Fold Map (Li Bai × Du Fu) | Explore · Dynastic Arcs | Blind-Pin Pass Quiz |
|---|---|---|---|
| <img src="docs/screenshots/map.webp" width="195" alt="Phone High Tang Atlas"> | <img src="docs/screenshots/journey.webp" width="195" alt="Li Bai and Du Fu Dual Journey"> | <img src="docs/screenshots/persons.webp" width="195" alt="Explore Dynastic Arcs"> | <img src="docs/screenshots/quiz.webp" width="195" alt="Phone Locate Quiz"> |

## Ways to explore history in Yuji

**Watch borders move across living terrain.** 223 dated snapshots from 403 BCE to 1948 CE sit over 283 tiled shaded-relief maps, rivers, corridors, cities, passes, and dynastic circuits. Tap **Bare Map** whenever you want every button out of the way — just mountains, water, and shifting frontiers.

**Tap anywhere — even your hometown — and read its two millennia.** You don't have to pick a famous capital. Long-press any coordinate to see which state held it in that year, then unroll its full dynastic ownership timeline. The bottom **World at the time** bar stays synced as you scrub, showing what unfolded elsewhere on Earth in the same era.

**Walk with a poet, or put two lives on the same map.** Follow Su Shi's exiles to Huangzhou, Huizhou, and Danzhou, or Xuanzang's trek west; compare two or more journeys side by side on longitude-folded maps (like Li Bai × Du Fu) to see when and where their paths crossed. You can also step through **dual-camp campaign sandboxes**, watching routes advance and territory change hands stop by stop.

**Turn a line of poetry into a geography challenge.** In **Locate**, all place names disappear. Given only terrain and a historical clue, drop a pin where you think the pass or city lies — earn a score and classical rank by distance, then read the story and source behind it. Play a Daily Challenge or a ten-question ranked round.

**Unfold a whole reading desk on a tablet.** On wide screens, Yuji shifts into a workspace: a slim rail on the left (with an expandable landmark list), a full-bleed map in the center, and a floating **Explore Workspace** on the right. Scrub the timeline while reading four-stage dynastic arcs, tracing person-to-person relation graphs, or asking the AI guide *why* — dragging the map never interrupts your conversation.

![Tablet immersive High Tang atlas and Explore workspace](docs/screenshots/tablet-map.webp)

**Built-in guqin music, and 18 expansion packs by dynasty.** Five public-domain guqin recordings (*Flowing Water*, *Wild Geese over the Sands*, *Three Refrains at Yangguan*, *Evening Song of the Drunken Fisherman*, and *The Mad Drunkard*) are bundled for offline playback in a quiet floating mini-bar, alongside optional system narration. **Archive** ships **18 built-in expansion packs** — 16 dynasty detail packs from Warring States to Qing, *High Tang Poetry Road*, and hand-drawn *Tang Ten & Fifteen Circuits* geometry (5,300+ extra events, figures, relations, and journeys) — with filtering, one-tap toggles, and SHA-256 verified online updates. Plug in your own AI API key for a citation-grounded historical guide whose links jump straight back to the map; without a key, every offline feature works in full.

| 18 Expansion Packs Manager | Five Built-in Guqin Tracks |
|---|---|
| <img src="docs/screenshots/settings.webp" width="215" alt="Expansion Packs Manager"> | <img src="docs/screenshots/audio.webp" width="215" alt="Built-in Guqin Tracks"> |

## Install & Build

- **Android**: Download the latest APK from [Releases](https://github.com/kexuejin/yuji/releases) (Android 8.0+). Core maps, all 18 packs, and the five guqin tracks are bundled for offline use.
- **iOS**: Open `iosApp/Yuji.xcodeproj` in Xcode 26+ and run on a simulator or device (iOS 15+).

To build from source (requires JDK 21 and Android SDK 36; base data shards and packs are committed, and zero-native pure-Kotlin builds work out of the box):

```bash
git clone https://github.com/kexuejin/yuji && cd yuji
./gradlew :atlasCore:jvmTest :composeApp:jvmTest -Pyuji.enableHearth=false
./gradlew :androidApp:installDebug -Pyuji.enableHearth=false
```

> The project splits into `:atlasCore` (pure KMP engine/data/protocol layer) and `:composeApp` (Compose Multiplatform UI layer). The optional Rust/KMP `Hearth` AI session engine is toggled via `-Pyuji.enableHearth=true` (falling back to `:atlasCore`'s pure-Kotlin `AiOrchestrator` + `AiSession` when disabled). Architecture, pack specs, and verification gates live in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) and [docs/PACK_PROTOCOL.md](docs/PACK_PROTOCOL.md).

## Send a year and a place

Share any city, figure, or journey card to generate a `yuji://` link:

- A year and place: `yuji://atlas?year=744&place=长安`
- Dual-journey view: `yuji://atlas?persons=libai,dufu`
- A coordinate: `yuji://atlas?probe=108.94,34.26&year=744`

Tap it (or paste it under **Archive → Open Deep Link**) and the map opens on that exact year and spot.

## Why "Tracks of Yu"

*Yuji* (禹迹, "tracks of Yu") comes from the legend of the Great Yu, who surveyed the land and divided it into the Nine Provinces. The *Yu Gong* chapter of the *Book of Documents* opens with Yu "laying out the land, following the mountains and cutting the trees, and determining the high mountains and great rivers"; the *Zuo Zhuan* quotes "vast are the tracks of Yu, drawn as the Nine Provinces." The Southern Song *Map of the Tracks of Yu* (1136, now in the Xi'an Beilin), carved on a *jili huafang* grid, is one of the earliest surviving Chinese stone maps.

The name points to the three things this project brings together: **territory, chronology, and journeys**. The vermilion grid in the app icon is that same *jili huafang* grid.

## Data & License

- Code and self-produced data: GPL-3.0 ([LICENSE](LICENSE)); additional terms for App Store distribution are in [LICENSE-EXCEPTION-APPSTORE.md](LICENSE-EXCEPTION-APPSTORE.md).
- Data is adapted from [DeanChensj/jiangshan-map](https://github.com/DeanChensj/jiangshan-map) (GPL-3.0). This is an **unofficial** third-party derivative work (see [NOTICE](NOTICE)); the prefecture layer (CHGIS) and modern province boundaries (DataV) cannot be redistributed and are stripped during preparation — absent from all code, screenshots, and releases. Sources, exclusions, and recomputation steps are documented in [DATA_PROVENANCE.md](DATA_PROVENANCE.md).

## Contributing & Credits

Spot a historical error, want to add a journey, or feel like hacking on the map? Issues and pull requests are welcome — for data fixes, the year, place name, and a source help most ([CONTRIBUTING.md](CONTRIBUTING.md)). Report security issues privately per [SECURITY.md](SECURITY.md).

Thanks to the upstream data and content authors, LXGW WenKai, Lucide, Compose Multiplatform, and all open-source dependencies listed in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
