# Release notes

What changed in each build sent to Play, with the "What's new" text pasted
into the release (Play allows 500 characters per language). Newest first.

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
