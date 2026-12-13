# Revamp: modern Compose app (decided 6 Dec 2026)

Rohan asked for a complete revamp of the code to modern Compose and Android standards. The logic and data layer
(planner, prices, zones, walking, place search, the QA hunter) is kept and made safer; the app shell and every screen
are rebuilt. The new app grows **alongside** the current one (Settings → "Try the new app"), screen by screen, and
replaces it only when it does everything the old one does. No big-bang switch; every step is a green build.

## Standards

| Area | Standard |
|---|---|
| UI | Jetpack Compose, Material 3; the app's palettes (Indigo, Aurora, Winter) as a real theme |
| Navigation | Single activity, Navigation Compose with type-safe routes; bottom bar tabs with their own back stacks; Chat and Settings as destinations; deep links from notifications |
| State | MVVM / unidirectional data flow: a ViewModel per screen exposes one immutable `UiState` (StateFlow); screens only draw it and send events |
| Async | Kotlin coroutines and Flow in ViewModel scopes: a new question cancels the old one, timeouts everywhere, no raw thread pools |
| Data | Repositories return results as values: `Outcome.Ok(data, source)`, `Outcome.Saved(data, age)`, `Outcome.Failed(reason)`; no global "last error" variables |
| Wiring | Hilt (dependency injection) |
| Settings | DataStore instead of SharedPreferences |
| Build | Gradle version catalog (`gradle/libs.versions.toml`) |
| Tests | Logic unit tests, Compose UI tests on Robolectric (no emulator needed), live tests, QA hunter, mutation test |

## Tabs (decided 6 Dec 2026)

**Go** (start screen) · **Ask** · **My chargers** · **Energy** · **Trip**, with Settings in the top bar. Energy ("Use your
sun first", added 13 Dec 2026, see [SUN.md](SUN.md)) is new in the new app only. Home's useful part (Home charger
and favourites, live status, alerts, charging session) became My chargers; Cost folded into Go's verdict and each
charger's price; the greeting and "Arrive smart!" sit at the top of Go. The widget and Quick Settings tile keep showing
Home charger.

## Package layout (new code)

```
io.github.rohantare17.wisp.app            AppActivity, navigation, theme
io.github.rohantare17.wisp.app.ui.<screen> one package per screen: Screen.kt (Compose) + ViewModel.kt + UiState
io.github.rohantare17.wisp.app.data        repositories over the existing sources, returning Outcome
```

The existing logic files (`Planner`, `ParkCharge`, `Picks`, `ZoneMath`, `AskRules`, `NlZones`, …) stay where they are
and are called by the repositories.

## Phases

| # | Phase | Done when |
|---|---|---|
| 0 | Foundation: version catalog, Compose, Hilt, serialization; theme; navigation shell with tabs, Chat, Settings; preview entry in the old app | builds green; Compose UI test proves tabs and back stacks work |
| 1 | Data layer: `Outcome` results, coroutines, repositories for zones, garages, chargers, places, walking, free spots; globals removed | live + QA tests green on the new layer |
| 2 | Go screen: search, time/duration/battery, modes, checklist, best plan, list, details, navigate | matches the old Go screen; UI tests for the main flows |
| 3 | Chat: questions, "Which one?", answers, road-trip animation, voice | matches the old chat |
| 4 | My chargers (favourites, live status, alerts, session, prices), Trip | match the old screens |
| 5 | Settings (Offline cities, profile, themes), onboarding, widget and tile hooks | match the old screens |
| 6 | Switch: the new app becomes the launcher; old UI deleted; DataStore migration | old MainActivity and its screen files removed |
