# Zugbüro

An Android app for working on long regional train rides with a
Deutschlandticket: from a station near you, it lists the RE, RB and S-Bahn
trains leaving, where each goes and how long it takes, and what matters for
working on board.

- **Starts here**: the train begins at your station, so it's empty when it opens.
- **Plugs**: from your own rides on that line, else what the operator publishes
  (`app/src/main/assets/plugs.json`).
- **Crowding** and **dead spots**: from your own rides only.
- **Passport**: the train leaves Germany, or ends within a short hop of a border.
- **Home by**: when you'd be home if you turned back at the end.
- **Delays and cancellations**: late trains show it, cancelled ones stay in the
  list struck through, and on a ride (or a train you asked about) you're told
  when it's late past your threshold, cancelled or ending early.
- **One change**: bigger places one change away come second.
- **The map**: everywhere one train reaches, and your rides coloured by signal.
- **Offline**: Berlin-Brandenburg's timetable on the phone (VBB, CC BY 4.0).

A ride is logged from the phone: two questions as it starts (crowding, a plug
at your seat), an optional note, and, if you turn it on, your location and
signal every few seconds.

In English and German.

## Privacy

Everything stays on the phone: rides, notes, answers, signal tracks, home and
pinned stations. There's no account and no server of ours. Rides leave the
phone only as a file you export, or in Android's own backup if you have it on.

What is sent, and to whom:

| To | What | Why |
|---|---|---|
| [Transitous](https://transitous.org) | a station or place, a time | finding trains and journeys |
| Transitous | the station nearest your home (not your address) | "home by" |
| Transitous | where you are, rounded to about 100 m | how soon you can reach a station further than a walk (only with "Use my location" on) |
| [OpenFreeMap](https://openfreemap.org) | the map tiles of the area you look at | the map |
| GitHub | a download of the timetable file | offline search |

Your location is used only if you turn it on: "Use my location" (the nearest
stations) and "Record signal on rides" (a ride's track). Both are off at first.
Privacy policy: https://anishanilkumar.com/zugbuero/privacy/

## How it works

| | |
|---|---|
| Trains and journeys | Transitous (MOTIS), asked from the phone (`data/Search.kt`, `data/Transitous.kt`). Its [rules](https://transitous.org/api/): open source, a User-Agent with a contact, answers cached, the big searches (plan, one-to-all) rationed per phone per day, and its [sources](https://transitous.org/sources/) linked from every screen with results |
| Offline timetable | `tools/offline.py` builds Berlin-Brandenburg's trains from [VBB's GTFS](https://www.vbb.de/vbbgtfs) into an SQLite file; `.github/workflows/timetable.yml` does it every Saturday and publishes it as the release `timetable` |
| Borders | `assets/borders.json`, from Natural Earth (public domain) |
| Map | MapLibre with OpenFreeMap's tiles (OpenStreetMap data, © OpenMapTiles); online only |
| Words | `tools/strings.py` holds every string in English and German side by side and writes `res/values{,-de}/strings.xml` |

It began as RE, a section of a private household app; the server half of RE
is [anishanilkumar/re](https://github.com/anishanilkumar/re), whose search
logic `Search.kt` follows.

## Building

    ./gradlew testDebugUnitTest     # the logic, and the screens drawn on the JVM (pictures in app/build/outputs/roborazzi)
    ./gradlew assembleDebug
    ./gradlew bundleRelease         # for Play; signed when keystore.properties (gitignored) names the upload key
    python3 tools/strings.py        # after changing any words
    python3 tools/offline.py bb.sqlite [vbb.zip]

## Publishing

See [docs/play/](docs/play/): the store listing in both languages, the Data
safety and content rating answers, the background-location declaration, and
the release checklist.

## Licence

GPL-3.0-or-later. Map and timetable data keep their own licences (above).
