# Wisp architecture

The app answers one question: **where to park, whether to charge, and how far to walk**, with one transparent
verdict against your home price. *Arrive smart!*

## The rule that matters most

**Every park/charge answer comes from one planner.** Screens (Go, chat, trip, "charge here") ask the planner and
display what it returns. They never price, rank or decide anything themselves. A fix in the planner therefore
lands everywhere at once. (Before the clean-up, park + charge was built three times inside `MainActivity`, and
fixes kept missing copies.)

## Layers

```
 screens      ui/        Home · Go · Trip · Cost · Settings · Chat        display only
                │
 planner      plan/      Planner: place → options → prices → walking → ranking → verdict + confidence
                │        ParkCharge (scoring, verdict rules), Battery, ZoneMath
 data         data/      RDW zones & garages · NDW chargers & tariffs · OpenStreetMap car parks ·
                         address search (PDOK/Photon/Nominatim) · walking routes · weather
                         one cache rule (Http.getCached) · every answer carries Source (who, how old, trust)
 language     ask/       AskRules: free text → intent, place, time, duration, battery
```

One `app` module, one package (decided 6 Dec 2026). Files are named by layer and screen (`Planner.kt`, `GoScreen.kt`,
`NlZones.kt`…; see the code map in the README). Screen files are `MainActivity` extension functions; the state stays
in `MainActivity`. Moving to a package per layer is a later, optional step; split into modules only if build times hurt.
CI fails the build if any source file grows past 1,000 lines.

### Trust levels

| Trust | Examples | May be the "Best plan"? |
|---|---|---|
| `OFFICIAL` | RDW zone and garage tariffs, NDW published charger prices | yes |
| `SAVED` | an official answer from the phone's saved copy or the copy packed into the app | yes, labelled with its date |
| `COMMUNITY` | OpenStreetMap car parks with a name or size, your own tips | only when nothing official exists, labelled |
| `ESTIMATE` | typical card prices, straight-line walking when routing is down | never as the headline; shown with ≈ |

When official data can't be loaded, the app **says so** and makes no plan from guesses.

### Caching

* City parking tables (rules, paid hours, tariffs, outlines) are downloaded **per municipality**, cached a day,
  used at once for up to 14 days (refreshed in the background), and prefetched daily for your Offline cities.
* Eindhoven, Amsterdam, Amstelveen and Utrecht are packed into every build as a last resort.
* Cache keys never contain the current time.

## Tests

* Unit tests (`./gradlew testDebugUnitTest`) on every push.
* Live tests (`LIVE=1`) against the real services: language scorecard, real places, and **real-price ground truths**
  (Gelderlandplein, Utrecht 7100, Eindhoven A11/B11, De Burger after 21:00…). A wrong price or place blocks the
  release. An outside service being down is reported as WARN and does not block.

## Working rules

* **Feature freeze during the clean-up**: bug fixes only (decided 6 Dec 2026).
* Small commits, each behind a green build. No rewrites.
* Bugs go in `docs/BUGS.md`, with the screenshot's facts written out, and a ground-truth test where possible.
* Every release lists its changes (`CHANGELOG.md`).
