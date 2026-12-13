# Wisp 🅿️⚡ *wisely parked*

**Where to park, whether to charge, and what the whole visit really costs.** An Android app for electric-car drivers in the Netherlands.

You type (or say) where you're going: *"Dinner at Stratumseind, Friday 21:00, 2 hours."*
Wisp checks the official parking zones, garages, real walking routes and charger prices, and gives one honest answer:

> ⚡ Charge at Raiffeisenstraat: +12 kWh for €3.91, parking there free at that time (zone A11)
> ✅ €0.29 cheaper than the same energy at home

**Why:** the cheapest kWh is often not the cheapest visit. A charger at the Amsterdam Zuidas at €0.36/kWh looks like a bargain, until you add €12.57 of parking for three hours. Wisp tells you *don't charge here*.

## Download

Android only. Get **Wisp.apk** from [Releases](../../releases/latest), open it on your phone and allow the install. Android will warn that the app is from outside the Play Store; that's expected for an app shared on GitHub.

Free, no account, no ads, no tracking. Your searches, places and voice stay on your phone.

## What it does

- **Go:** one box for where you're going. Street zones and garages with the tariff for *your* time, probably-free streets, real walking routes, your battery and the weather, combined into one ⭐ best plan, plus the cheapest and the closest option.
- **Ask:** questions in plain English or Dutch, by text or voice: *"cheapest charger near Utrecht Centraal"*, *"where can I eat while I charge?"*
- **Charge or not:** every plan compares charging there (kWh, start fee, the extra parking) with the same energy at home, and says *charge here* or *charge at home*.
- **Energy (new app, beta): use your sun first.** Net metering ends on 1 January 2027: power you send to the grid earns almost nothing. Wisp reads the sun forecast for your town and tells you the best hours to charge the car, heat water and run appliances, plans tomorrow the evening before, and opens the app you already use. No account, no bill, no address. See [docs/SUN.md](docs/SUN.md).
- **My chargers:** live status of your favourite chargers, an alert when one frees up, a widget and a quick-settings tile.
- **Voice for expats:** speak English with Dutch place names, in any accent. Speech runs on OpenAI's open Whisper model, offline on the phone.
- **Offline cities:** a city's parking rules kept on the phone, so answers come instantly and still work when the register can't be reached.

## Honest by design

- **Every answer shows why**, and where its numbers come from (official, community, or an estimate).
- **No guessing on missing data:** if the official parking register doesn't answer, Wisp says so instead of calling a street free.
- **Prices are the operators' published tariffs** (NDW). Your own charge card or app can make a session cheaper or dearer; choose your card in Settings and the prices follow it.
- **Always check the signs on site.** Local rules can change faster than open data.

## How it's tested

Every build runs unit tests plus live tests against the real data: real questions with known right answers, park-and-charge cases in several cities, and a **QA agent** that drops pins at random places across the country at tricky times (just before or after paid hours, late evening) and checks every answer against a set of rules. A mutation run deliberately breaks the code to check that the tests catch it.

## Built on open data

- Parking zones, tariffs and garages: **RDW**, Nationaal Parkeer Register
- Chargers, availability and tariffs: **NDW**, Nationaal Dataportaal Wegverkeer
- Car parks, places, walking routes: **© OpenStreetMap contributors** (ODbL), via Overpass, Photon, Nominatim and the FOSSGIS OSRM router
- Street parking spaces: **PDOK**, BGT (CC BY 4.0); place search: PDOK Locatieserver
- Weather: **Open-Meteo**; voice: **OpenAI Whisper** via whisper.cpp

## How it was built

Kotlin, with a modern Jetpack Compose rebuild in progress (Material 3, MVVM with StateFlow, Hilt, coroutines). See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/REVAMP.md](docs/REVAMP.md).

Built by Rohan Tare, with AI as a pair programmer: I set the direction, made the calls and tested; AI wrote most of the code with me.

© Rohan Tare. All rights reserved. You're welcome to read the code and install the app.
