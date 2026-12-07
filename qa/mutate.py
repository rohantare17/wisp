"""Put one of the real bugs back into the code (a "mutant"). The tests must catch every one; a mutant that
survives means a test is blind to that bug. Usage: python3 qa/mutate.py <name>   (name 'none' = baseline)."""
import sys

D = 'app/src/main/java/io/github/rohantare17/wisp/'
MUTANTS = {
    # Real bugs from 6 Dec 2026, put back exactly.
    'charging-leak': (D + 'ParkCharge.kt', 'val extra = chargeCost + (park - parkOnly).coerceAtLeast(0.0)',
                      'val extra = (o.total!! - parkOnly).coerceAtLeast(0.0)'),   # the €0.12/kWh bug
    'tie-longer-walk': (D + 'Picks.kt', '{ cents(score(it)!! + 2 * walkMin(it) * walkValuePerMin) }, { walkMin(it) }',
                        '{ cents(score(it)!! + 2 * walkMin(it) * walkValuePerMin) }, { -walkMin(it) }'),   # the €5.30 tie
    'outage-called-official': (D + 'Planner.kt', 'officialFailed != null -> Source("Parking", Trust.ESTIMATE,',
                               'officialFailed != null -> Source("Parking", Trust.OFFICIAL,'),
    'outage-hidden': (D + 'Planner.kt', '.also { if (NlZones.lastError != null) officialFailed = "zones: ${NlZones.lastError}" }',
                      '.also { }'),   # De Burger 21:00: failure silently treated as "no zones"
    'petrol-station': (D + 'Parking.kt', 'if (tags.optString("name").isBlank() && fuel.any { Geo.distanceM(la, lo, it.first, it.second) < 60 }) continue',
                       ''),
    'straight-line-walks': (D + 'Walking.kt', 'if (todo.isEmpty()) return', 'return'),
    'words-vs-price': (D + 'ParkCharge.kt', 'return if (c < 0.005) Parking(0.0, "zone ${z.areaId} (next to it)", "right next to zone ${z.areaId}, which is free at this time: check signs", true)',
                       'return if (false) Parking(0.0, "", "", true)'),   # Veldhoven: "assumed paid" at €0.00
    # Classic maths slips.
    'day-ticket-ignored': (D + 'ZoneMath.kt', 'return options.filter { it.first >= paid }.minOfOrNull { it.second }',
                           'return options.filter { it.first >= paid }.maxOfOrNull { it.second }'),
    'paid-hours-boundary': (D + 'ZoneMath.kt', 'if (paid <= 0) return 0.0', 'if (paid < 0) return 0.0'),
}

name = sys.argv[1]
if name == 'none':
    print('baseline: no mutation'); sys.exit(0)
f, old, new = MUTANTS[name]
s = open(f).read()
if s.count(old) != 1:
    sys.exit(f'mutant {name}: the code it targets has changed ({s.count(old)} matches) - update qa/mutate.py')
open(f, 'w').write(s.replace(old, new))
print(f'mutant {name} applied to {f}')
