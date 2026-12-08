# Release checklist

Done in the repo:
- [x] GPLv3, source public, no tracking or ads libraries
- [x] English and German (`tools/strings.py`)
- [x] Privacy note on first start and in Settings; privacy policy page written
- [x] Credits in the app (Transitous, OpenStreetMap, OpenFreeMap, VBB, Natural Earth, libraries)
- [x] Misleading Claims (rejected 2026-12-01): official government sources linked in the description, in Settings → Official sources and under each passport note; "not a government app" disclaimer at the top of the description and in the app
- [x] targetSdk 36, minSdk 29

Testing on a phone: Play's automatic protection is on, so a copy not installed
by Play refuses to open ("Get this app from Play"). Don't sideload, not even the
signed universal APK from the App bundle explorer: put the build on internal
testing and update from the Play Store. If a sideload got there first, publish a
build with a higher version code; Play installs it over the top as an update and
the data stays.

Your steps:
- [ ] Send the Transitous email (`transitous-email.md`) and wait for an answer
- [ ] Check the name: Play search for "Zugbüro", and the DPMA register (https://register.dpma.de)
- [x] Privacy policy and Impressum published on anishanilkumar.com/zugbuero/
- [x] Make the upload key (below) and keep it backed up
- [x] Create the app in Play Console (default language English, free)
- [x] App content: privacy policy, Data safety (`data-safety.md`), content rating (`content-rating.md`), target audience, foreground service (`foreground-service.md`, with the video)
- [x] Store listing (`listing.md`), graphics, screenshots
- [x] Closed testing: accepted by Play 2026-12-08
- [ ] 12+ testers opted in, for 14 days in a row (production access from 14 days after the twelfth opts in); new builds to them with `./gradlew publishReleaseBundle --track alpha`
- [ ] Apply for production access, then release

The upload key (Play App Signing keeps the real signing key; this one only uploads):

    keytool -genkeypair -v -keystore zugbuero-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000

Then `keystore.properties` beside it (gitignored):

    storeFile=zugbuero-upload.jks
    storePassword=…
    keyAlias=upload
    keyPassword=…

## Publishing from the terminal

Set up 2026-12-07. Builds go to Play from the Mac (or Claude Code), not the Console:

    ./gradlew publishReleaseBundle                  # internal testing
    ./gradlew publishReleaseBundle --track alpha    # closed testing

- Service account `play-publisher@play-publishing-517001.iam.gserviceaccount.com`,
  in the Google Cloud project "Play publishing" (Google Play Android Developer
  API on, no Cloud roles). In the Play Console (Users and permissions) it may,
  for Zugbüro only: release to testing tracks, manage testing tracks, manage
  store presence. Not production: promoting to production stays in the Console.
- Its JSON key: `~/.config/play-publisher/play-publisher.json` (mode 600),
  outside every repo. Back it up like the upload key; if it leaks, delete the
  key in Cloud Console (IAM, Service accounts, Keys) and make a new one. Another
  place: `playCredentials=` in keystore.properties, or `$PLAY_CREDENTIALS`.
- What's new: `app/src/main/play/release-notes/{en-US,de-DE}/default.txt`
  (500 characters each); keep the history in `release-notes.md`.
- The store listing and screenshots are edited in the Console, not pushed
  from here (`publishListing` would overwrite them with whatever is in
  `src/main/play/listings`, which isn't kept).
- Screenshots from `graphics/` to Play, without touching the text (done
  2026-12-07): `./gradlew bootstrapListing` (brings the live listing down), put
  `graphics/phone-N-*-en.png` in `app/src/main/play/listings/en-US/graphics/phone-screenshots/`
  as `N.png`, `./gradlew publishListing`, then delete what bootstrap wrote
  (`listings/`, `contact-*.txt`, `default-language.txt`, the extra release notes)
  and `git checkout app/src/main/play/release-notes`.
- Checked with `./gradlew bootstrapListing` (read-only): the listing and
  screenshots came down. Its in-app products step fails for lack of the
  payments permission, which this account doesn't need.
- Friday isn't on Play; the same account could be given Friday's app if it ever is.
