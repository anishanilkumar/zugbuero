# Foreground service declaration

Play Console → App content → Foreground service permissions. The app declares
`FOREGROUND_SERVICE_LOCATION` for the ride recorder (`data/Recorder.kt`).

It does **not** ask for background location (`ACCESS_BACKGROUND_LOCATION`): the
recorder starts when the user taps **Start ride** with the app open, shows a
notification for as long as it runs, and stops when the ride ends. That is
"while in use" access, so no background-location declaration is needed.

Description to paste:

> When the user starts a ride and has turned on "Record signal on rides", the
> app records the phone's location and mobile signal every few seconds until the
> ride ends, to show the user where the signal drops on that line. The recording
> stays on the device. The service runs only during a ride the user started,
> with a visible notification that also ends it.

**Video** (required): a screen recording of Settings → turn on "Record signal on
rides" → a train → Start ride → the notification → End ride. Record it on the
phone (Quick Settings → Screen record) and upload it unlisted to YouTube.

`READ_PHONE_STATE` only names the network (LTE, 5G) beside the signal on a
recorded ride; it's optional and not a restricted permission.
