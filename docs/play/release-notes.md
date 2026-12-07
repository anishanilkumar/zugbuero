# Release notes

What changed in each build sent to Play, with the "What's new" text pasted
into the release (Play allows 500 characters per language). Newest first.

## 0.1.22 (2026-12-07)

Since 0.1.19, from the first week's use:

- **The board shows only what the Deutschlandticket covers.** Flixtrain, European
  Sleeper, Nightjet and the like were filed as regional trains by their feeds and
  slipped in; now they're left out by operator and line (`data/Ticket.kt`), on the
  board and in every journey searched. Regional trains that cross a border stay.
- **No big city's S-Bahn in the city**: Berlin, Hamburg, München, Rhein-Main and
  Stuttgart by their S-Bahn company; Köln, Düsseldorf, the Ruhr and Nürnberg by
  where you board. Elsewhere (Mitteldeutschland, Rostock, Hannover) the S-Bahn runs
  like a regional train and stays.
- **Go back without Transitous**: no signal, Transitous down, or the day's
  searches used up, the phone's timetable gives the first direct train back from
  each stop (Berlin-Brandenburg, no live times), and says so.
- **Searches kept on the phone**: journeys and other answers kept five minutes or
  more are saved to the app's cache, so closing the app doesn't lose them; "home
  by" and the ways back are kept half an hour. Opening a train again costs nothing.
- **Pins explained**: under the pin buttons, what a pin and the favourite do; and
  a list of pinned stations in Settings (favourite, unpin).

What's new (en):

> The board now shows only trains your Deutschlandticket covers, and no city S-Bahn in Berlin, Hamburg, Munich and other big cities. "Go back" works from the phone's timetable when there's no signal. Searches are kept, so looking again costs nothing. Pinned stations are explained, and listed in Settings.

What's new (de):

> Die Tafel zeigt jetzt nur Züge, die dein Deutschlandticket abdeckt, und keine S-Bahn in Berlin, Hamburg, München und anderen Großstädten. „Zurückfahren“ geht ohne Netz mit dem Fahrplan auf dem Handy. Suchen werden gespeichert, nochmal schauen kostet nichts. Angeheftete Bahnhöfe werden erklärt und in den Einstellungen aufgelistet.

## 0.1.19 (2026-12-07)

Since 0.1.15:

- **Tell Friday about rides** (Settings, off at first). Shown only when Friday,
  the author's own app, is installed and signed with its key. Then Zugbüro
  tells Friday, on the same phone, when you choose a train and when a ride
  starts and ends: line, direction, departure and arrival. An Android
  broadcast to Friday's package alone (`data/FridayLink.kt`); nothing goes
  over the network, never where you are. Friday accepts it only from
  Zugbüro's Play signing key.
- The privacy policy and the README say so (a paragraph each).
- Data safety form: unchanged. Nothing new leaves the phone, and Google's
  "collected" means sent off the device (`data-safety.md`).

What's new (en):

> Settings has a new, optional link to Friday, the developer's own app. It shows only if Friday is installed, is off until you turn it on, and nothing leaves your phone. Everything else is as before.

What's new (de):

> In den Einstellungen gibt es eine neue, freiwillige Verbindung zu Friday, der eigenen App des Entwicklers. Sie erscheint nur, wenn Friday installiert ist, ist aus, bis du sie einschaltest, und nichts verlässt dein Handy. Sonst bleibt alles wie bisher.

Screenshots: taken again on a phone (1080 × 2110, the status and navigation
bars cut off), English, in `graphics/`.

## 0.1.15 (2026-12-01)

Nearby stations ask Transitous for an area, not your spot; official sources
for everything from government bodies, and "not a government app"; dead spots
ahead from the Bundesnetzagentur's network map; a widget, the last train home,
day trips, journeys by Deutschlandticket only.
