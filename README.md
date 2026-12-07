# Zugbüro

An Android app for working on long regional train rides with a
Deutschlandticket: from a station near you, it lists the RE, RB and S-Bahn
trains leaving (only what the ticket covers, and no big city's own S-Bahn
inside the city), where each goes and how long it takes, and what matters for
working on board.

- **Starts here**: the train begins at your station, so it's empty when it opens.
- **Plugs**: from your own rides on that line, else what the operator publishes
  (`app/src/main/assets/plugs.json`).
- **Crowding** and **dead spots**: from your own rides only.
- **Passport**: the train leaves Germany, or ends within a short hop of a border.
- **Home by**: when you'd be home if you turned back at the end.
- **Delays and cancellations**: late trains show it, cancelled ones stay in the
  list struck through, and you're told when your train is late past your
  threshold, cancelled or ending early (with where it is now). Your train is the
  one you're on, and the one you chose as your next train: one at a time, so
  choosing another replaces it, and starting a ride lets the others go.
- **Where it is**: a train's stops on a line that fills as it goes by, with live
  times (the DB app's way), asked again every minute while it's on screen. Your
  next train sits at the top of the board, and while you wait for it or ride, a
  quiet notification says when it leaves or the next stop and when you're there.
- **Go back**: on a ride, when you ask, where you could get off to turn back: the
  next stops, each with the train back, the wait and when you'd be home (or back
  where you got on), by shortest wait or home soonest. One journey search per stop.
  Without Transitous (no signal, down, or the day's searches used up), the phone's
  timetable gives the first direct train back from each stop, without live times.
- **One change**: bigger places one change away come second.
- **The map**: where the trains from your station end, each one's stop nearest your
  home (in gold, within 20 km), and your rides coloured by signal: drawn along the
  rails (the route Transitous has for the train, kept with the ride), each stretch
  by the reading nearest it. The phone's own fixes zig-zag on a train (the network's
  guesses are hundreds of metres off), so they're only used for the colour; a ride
  without its route is drawn from them, cleaned of the jumps.
- **Earlier trains**: the board goes back up to three hours, so a ride can be
  started on a train you got on without searching.
- **Dead spots ahead**: on a ride, three minutes before a stretch without signal, a
  notice to download what you need; on a train's page and the ride, the stretches
  ahead. From your own rides on the line, and the Bundesnetzagentur's network map
  (where at most one network covers, outdoors) kept in the offline timetable. The map
  rarely finds holes on the main lines (on paper they're covered outdoors); your rides
  are what finds the real ones.
- **Day trips**: from the board, out on one of its trains and back home (or to where
  you set off) by a time, with at least so long there; the best ten, longest stay
  first. One search for the whole way back (Transitous's one-to-all, backwards).
- **The last train home**: a ride that ends more than 30 km from home leaves you away;
  the board shows tonight's last way home, and you're told an hour and a quarter of an
  hour before it leaves, and again if it changes. "I'm home" (or the next ride) ends it.
- **A widget**: your next train, live, as the train notification says it; else the
  next long rides from your favourite station.
- **What the board shows** (`data/Ticket.kt`): no Flixtrain, night or cross-border
  operator's train, though their feeds file them as regional; regional trains that
  cross a border stay, with the passport. No S-Bahn of a big city boarded in it
  (Berlin, Hamburg, München, Rhein-Main, Stuttgart by their S-Bahn company; Köln,
  Düsseldorf, the Ruhr and Nürnberg by where you are); elsewhere the S-Bahn stays.
- **Pinned stations**: first in the row of stations; the first is your favourite
  (the board opens there within 30 km, and the widget shows it). Listed in Settings.
- **Deutschlandticket only**: every journey searched beyond regional trains (home by,
  the way back, the last way home, day trips) is by local and regional transport
  alone, never an ICE, IC or coach.
- **Rides you took**: from the log, find the train (where you got on, the day, about
  when, up to a week back) and log it: where you got off, the answers, a note. Any
  train that has arrived can be logged from its page too. Saved as the timetable had
  it, without a signal track.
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

**Friday** (`com.anishsheela.friday`, the author's own app). Only when Friday
is installed, and only if you turn on "Tell Friday about rides" (off at
first), Zugbüro tells Friday, on the same phone, when you choose a train and
when a ride starts and ends: the train's line, direction, departure and
arrival. It's an Android broadcast to Friday's package alone, sent only after
checking Friday is signed with its own key (`data/FridayLink.kt`); nothing goes
over the network, and never where you are. Without Friday the setting doesn't
show.
Privacy policy: https://anishanilkumar.com/zugbuero/privacy/

## How it works

| | |
|---|---|
| Trains and journeys | Transitous (MOTIS), asked from the phone (`data/Search.kt`, `data/Transitous.kt`). Its [rules](https://transitous.org/api/): open source, a User-Agent with a contact, answers cached (in memory, and on disk when kept five minutes or more, so reopening the app costs nothing), the big searches (plan, one-to-all) rationed per phone per day (40), and its [sources](https://transitous.org/sources/) linked from every screen with results |
| Your train | `data/TrainWatch.kt`: the notices and the train notification, checked every 4 min in the background (2 min by the ride recorder); `data/Where.kt`: where a train is, and the ways back |
| Network map | `tools/coverage.py` adds to the offline timetable the 100 m cells along the rail lines (VBB's shapes) where at most one network has 4G or 5G, from the Bundesnetzagentur's Mobilfunk-Monitoring (© Bundesnetzagentur, dl-de/by-2.0; grid © GeoBasis-DE / BKG); `data/Coverage.kt` reads it along a ride's route |
| Offline timetable | `tools/offline.py` builds Berlin-Brandenburg's trains from [VBB's GTFS](https://www.vbb.de/vbbgtfs) into an SQLite file; `.github/workflows/timetable.yml` does it every Saturday and publishes it as the release `timetable` |
| Borders | `assets/borders.json`, from Natural Earth (public domain) |
| Map | MapLibre with OpenFreeMap's tiles (OpenStreetMap data, © OpenMapTiles); online only |
| Words | `tools/strings.py` holds every string in English and German side by side and writes `res/values{,-de}/strings.xml` |

It began as RE, a section of a private household app (removed there once
Zugbüro replaced it); the server half of RE
is [anishanilkumar/re](https://github.com/anishanilkumar/re), whose search
logic `Search.kt` follows.

## Building

    ./gradlew testDebugUnitTest     # the logic, and the screens drawn on the JVM (pictures in app/build/outputs/roborazzi)
    ./gradlew assembleDebug
    ./gradlew bundleRelease         # for Play; signed when keystore.properties (gitignored) names the upload key
    ./gradlew publishReleaseBundle  # build and send it to Play's internal testing (docs/play/checklist.md)
    python3 tools/strings.py        # after changing any words
    python3 tools/offline.py bb.sqlite [vbb.zip]

## Publishing

See [docs/play/](docs/play/): the store listing in both languages, the Data
safety and content rating answers, the background-location declaration, the
release checklist, and the release notes (what changed in each build, and its
"What's new" text).

## Licence

GPL-3.0-or-later. Map and timetable data keep their own licences (above).
