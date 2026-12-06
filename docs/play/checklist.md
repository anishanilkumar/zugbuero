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
- [ ] Make the upload key (below) and keep it backed up
- [ ] Create the app in Play Console (default language English, free)
- [ ] App content: privacy policy, Data safety (`data-safety.md`), content rating (`content-rating.md`), target audience, foreground service (`foreground-service.md`, with the video)
- [ ] Store listing (`listing.md`), graphics, screenshots
- [ ] Closed testing: upload `app/build/outputs/bundle/release/app-release.aab` from `./gradlew bundleRelease`, add 12+ testers, keep it running 14 days
- [ ] Apply for production access, then release

The upload key (Play App Signing keeps the real signing key; this one only uploads):

    keytool -genkeypair -v -keystore zugbuero-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000

Then `keystore.properties` beside it (gitignored):

    storeFile=zugbuero-upload.jks
    storePassword=…
    keyAlias=upload
    keyPassword=…

## To-do: publishing from the terminal

Upload builds to Play from the Mac (or let Claude Code do it) instead of the
Console, for Zugbüro and for Friday if it ever goes to Play.

- [ ] Play Console: create a service account with release rights for the app, download its JSON key. Keep it on the Mac outside any repo (and backed up like the upload key).
- [ ] Add Gradle Play Publisher (`com.github.triplet.play`) to `app/build.gradle.kts`, reading the key's path from `keystore.properties` or an environment variable, never from the repo
- [ ] Try it on the testing track: `./gradlew publishReleaseBundle --track internal` (or the closed track)
- [ ] Write the command into this checklist once it works
