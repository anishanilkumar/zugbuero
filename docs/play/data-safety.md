# Data safety form

Play Console → Policy → App content → Data safety. "Collected" in Google's sense
means sent off the device, to anyone, even a third party that keeps nothing. The
app has no server, but its searches go to Transitous, so what they carry is
declared: collected, not shared (sent at the user's request, the "user-initiated
action" exemption), processed ephemerally.

Until 2026-12-01 the form said "No data collection", which contradicted the
location permission; that's corrected below.

- **Does your app collect or share any of the required user data types?** Yes
- **Is all of the user data collected by your app encrypted in transit?** Yes (HTTPS only)
- **Do you provide a way for users to request that their data be deleted?** No:
  nothing is kept off the phone (said in the privacy policy); uninstalling or
  clearing the app's data removes everything.

| Type | Collected | Shared | Ephemeral | Required or optional | Purpose |
|---|---|---|---|---|---|
| Location → Approximate location | Yes | No | Yes | Optional ("Use my location") | App functionality |
| Location → Precise location | Yes | No | Yes | Optional ("Use my location") | App functionality |
| App activity → In-app search history | Yes | No | Yes | Required | App functionality |

Why precise: "how soon you can reach a station" sends your position rounded to
about 100 m, and Google counts anything finer than about 3 km² as precise. The
nearby-stations search sends only a box around a 2 km grid point (approximate).
Search history: the station or address text you type goes to Transitous's
geocoder.

Telling Friday about rides (opt-in, 0.1.19): a broadcast to another app on
the same phone, never sent off the device, so not "collected"; and only at the
user's own switch, so not "shared" either. The form stays as it is.

Not collected: personal info, financial info, messages, photos, contacts, other
app activity, device IDs, diagnostics. A recorded ride's track never leaves the
phone. No analytics, no crash reporting, no ads.

# Location permissions declaration

Play Console → App content → Location permissions (new, compliance deadline
2027-01-28). The app asks for `ACCESS_FINE_LOCATION` (and coarse), never
background.

**User-facing features**: Search nearby, Live tracking.

**Precise location reason** (paste):

> Zugbüro uses precise location for two features the user turns on in Settings,
> and only while the app is in use. "Record signal on rides" records the phone's
> position and mobile signal every few seconds during a train ride the user
> started (a foreground service with a visible notification), to show where the
> signal drops along the line; approximate location is accurate only to about
> 2 km, which can't place a dead spot on a railway line. "Use my location"
> finds the nearest stations and how long it takes to walk to one; with
> approximate location the nearest station and the walking time would often be
> wrong. If the user grants only approximate location, the app still finds
> stations nearby. The recorded track stays on the phone. The app never asks
> for background location.
