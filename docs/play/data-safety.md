# Data safety form

Play Console → Policy → App content → Data safety. "Collected" in Google's sense
means sent off the device; the app has no server, but its searches go to
Transitous, so approximate location is declared, optional and ephemeral.

- **Does your app collect or share any of the required user data types?** Yes
- **Is all of the user data collected by your app encrypted in transit?** Yes (HTTPS only)
- **Do you provide a way for users to request that their data be deleted?** Nothing is kept off the phone; uninstalling or clearing the app's data removes everything (said in the privacy policy).

| Type | Collected | Shared | Optional | Ephemeral | Purpose |
|---|---|---|---|---|---|
| Location → Approximate location | Yes | No (sent at the user's request to find stations: the "user-initiated" exemption) | Yes ("Use my location") | Yes | App functionality |

Not collected: precise location (a recorded ride's track never leaves the
phone), personal info, financial info, messages, photos, contacts, app
activity, device IDs, diagnostics. No analytics, no crash reporting, no ads.
