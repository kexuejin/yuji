# Tracks of Yu · 禹迹

**Watch the shape of China change, year by year, on your phone.** An offline historical atlas: drag the timeline and the territory redraws; tap a city and read two thousand years of its names, rulers and events.

[中文](README.md) · [Changelog](CHANGELOG.md) · [Docs](docs/README.md)

[![ci](https://github.com/kexuejin/yuji/actions/workflows/ci.yml/badge.svg)](https://github.com/kexuejin/yuji/actions/workflows/ci.yml)
[![license: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)

![Year view: 403 BC, early Warring States](docs/screenshots/map.webp)

## What it is

A historical atlas you can carry. From 403 BC to 1948, more than two hundred dated maps put territory, cities, passes and rivers on one screen, with a timeline underneath: drag back to the Warring States, forward to the Republic.

No network needed, no account asked for. Install it and it works.

## What you can do

**Follow the territory.** Watch kingdoms rise and fall as you drag through the years. Cities, passes and rivers can be toggled, and the map zooms to the details.

**Open a city and read its two thousand years.** Chang'an, Luoyang, Guangzhou — each place has a card listing who ruled it, what it was called, and what happened there.

**Follow a person.** Su Shi exiled to Huangzhou, Huizhou, Danzhou; Du Fu sailing home from Sichuan — pick a journey and the map draws the route with its years.

**Turn a year and a place into a question.** The quiz page gives you a year and an event; find it on the map, and the answer comes with its source.

**Listen to five guqin pieces.** *Flowing Water*, *Wild Geese over the Sands*, *Three Refrains at Yangguan*, *Evening Song of the Drunken Fisherman*, *The Mad Drunkard* — public-domain recordings, played on demand.

| People | Quiz |
|---|---|
| <img src="docs/screenshots/persons.webp" width="200" alt="People"> | <img src="docs/screenshots/quiz.webp" width="200" alt="Quiz"> |
| Find historical figures by year and see where they were | Geography as a question, with the event and its source revealed |

## Install

**Android**: download `yuji-0.3.0.apk` from [Releases](https://github.com/kexuejin/yuji/releases) (about 45 MB) and install it. Android 8.0 or later. No network needed on first launch.

**iOS**: open `iosApp/Yuji.xcodeproj` in Xcode, pick a simulator or device, and run (Xcode 26+).

**Build from source** (developers):

```bash
git clone https://github.com/kexuejin/yuji && cd yuji
./gradlew :androidApp:installDebug
```

Requires JDK 21 and Android SDK 36. The data is committed, so a fresh clone builds without extra downloads. Details in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Share a place

Once Yuji is installed, links starting with `yuji://` open the matching view:

- a year and a place: `yuji://atlas?year=1000&place=长安`
- a coordinate: `yuji://atlas?probe=116.4,39.9&year=1000`

Cards and journeys in the app can generate such links, so a friend who taps one sees the same spot.

## Name

*Yuji* (禹迹, "tracks of Yu") comes from the legend of the Great Yu, who surveyed the land and divided it into the Nine Provinces. The *Yu Gong* chapter of the *Book of Documents* opens with Yu "laying out the land, following the mountains and cutting the trees, and determining the high mountains and great rivers"; the *Zuo Zhuan* (Duke Xiang, 4th year) quotes "vast are the tracks of Yu, drawn as the Nine Provinces." The Southern Song *Map of the Tracks of Yu* (1136, now in the Xi'an Beilin), drawn on a *jili huafang* grid, is one of the earliest surviving Chinese stone maps.

So the name points at the three things this project does: territory, chronology, and journeys. The vermilion grid in the app icon is that same *jili huafang* grid.

## Data and license

- Code and self-produced data: GPL-3.0 ([LICENSE](LICENSE)); extra terms for App Store distribution are in [LICENSE-EXCEPTION-APPSTORE.md](LICENSE-EXCEPTION-APPSTORE.md).
- Data is adapted from [DeanChensj/jiangshan-map](https://github.com/DeanChensj/jiangshan-map) (GPL-3.0). This is an unofficial derivative work; the prefecture layer (CHGIS) and modern province boundaries (DataV) cannot be redistributed and are stripped during preparation. Sources, exclusions and recomputation are documented in [DATA_PROVENANCE.md](DATA_PROVENANCE.md).

## Contributing

Issues and pull requests are welcome. For data corrections, the year, place and a source are the most useful things to include; see [CONTRIBUTING.md](CONTRIBUTING.md). Report security issues privately per [SECURITY.md](SECURITY.md).

## Roadmap

- [x] 0.1.0: map, timeline and the five pages
- [x] 0.2.0: data packs, language packs, AI Q&A, quality gates and automated releases
- [x] 0.3.0: release pipeline moved into CI
- [x] Pack management UI and in-app updates (SHA-256 verification, atomic swap)
- [x] A "Tang, detailed" pack (`tang-dao`): hand-drawn Ten Circuits regions that do not depend on non-redistributable data
- [x] Tablet, foldable and accessibility refinements (foldable workbench width, 48dp touch targets and WCAG contrast checks)

## Credits

the upstream data and content authors; LXGW WenKai, Lucide, Compose Multiplatform and the other open-source dependencies are listed in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
