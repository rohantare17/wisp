# Energy tab: "Use your sun first" (decided 13 Dec 2026)

## Why

From **1 January 2027** net metering (salderen) ends in the Netherlands. Power a home sends to the grid then earns
roughly 1–4 cents per kWh after return-delivery costs, while power from the grid costs about 28–30 cents. So every
kWh a home uses straight from its own panels is worth about **€0.26**, and every kWh it sends away is close to lost.
About 3 million Dutch homes have panels, far more than drive an EV: a much wider audience for Wisp.

The useful part is not "it's sunny, run the dishwasher" (people know that). It is: **when exactly** (hazy days, panel
direction, winter), **how much it's worth in euros**, and **planning the evening before** for people who are away
during the day. The biggest money is in big shiftable loads: the car first, then the boiler or heat pump.

## Principles

* **Transparency and a verdict** (as everywhere in Wisp): one window, the loads in it, euros saved. A grey day says
  *"Not worth shifting"* and sends nothing: telling people when not to bother builds trust.
* **No personal data by default.** A town or 4-digit postcode, kept to about 1 km. No account, no bill, no address.
  Euro amounts use Dutch averages and are labelled as estimates.
* **Wisp never controls devices.** It opens the app you already use (Kia, Home Connect, …), picked by you from the apps
  on your phone. No APIs, no accounts, works for every brand.
* **Few notifications**: evening plan (20:00), a morning update only if the window moved, "Use your sun now" only if
  nothing is planned. At most one of each per day, only above €0.50, never on a dark day. "Not today" snoozes.

## How it works

| Piece | File |
|---|---|
| Forecast: Open-Meteo hourly sunlight on the panels (`global_tilted_irradiance`, tilt/azimuth from your facing) and cloud cover, sunrise and sunset. Free, no key, cached an hour. | `app/data/SunData.kt` |
| Verdict per day: surplus = panels × sunlight − what the home uses anyway; the window is the run of hours with ≥ 1 kW surplus; fixed loads go in the sunniest hours, the car soaks up the rest; strong / cloudy / dark. Pure Kotlin. | `app/sun/SunPlanner.kt` |
| Notification rules. Pure Kotlin. | `app/sun/SunNudges.kt` |
| Hourly check worker, "Plan it" reminders, "Not today" | `app/sun/SunNotifications.kt` |
| Opening apps, reminders (behind an interface for tests) | `app/sun/SunDevices.kt` |
| Screens: Energy tab with the animated sun arc, Tomorrow's plan, Setup | `app/ui/sun/` |

Assumptions until personalised: 4 kWp (about 10 panels), 80% performance, 0.35 kW base load, buy €0.28, sell €0.02.

## Later

* Personalise: contract screenshot, annual statement (jaaroverzicht) or typed prices, read on the phone only, for
  exact euros and the yearly "what 2027 costs you" eye-opener.
* Panel size in setup; learning the real curve from the user's "done" ticks.
* Starting devices directly (Home Connect API, car APIs) only if people ask for it after using "Open app".
