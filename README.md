# WalkLoop

Created by Ernesto Batista Sánchez.

Circular walks from where you are: pick 2, 3 or 5 km (or another distance),
and WalkLoop proposes several different loop routes that start and finish at
your current location. It also checks the weather when you open it and tells
you whether it is a good time to walk, lets you share a route with friends so
they can join you, and tracks a monthly walking goal. Routes appear in a
sideways carousel you can swipe through. The main tabs separate route planning,
activity history and app settings. Share a finished walk as a vertical story image or invite friends directly from Settings.

## Install

1. Open the [latest release](https://github.com/ernestobatistasanchez/walkloop/releases/latest)
   and download `WalkLoop.apk`.
2. On your Android phone, open the downloaded file and tap **Install**
   (allow installs from your browser/files app if Android asks).
3. Open WalkLoop and allow location access so it can build routes from
   where you are and check the local weather.

**Version 1.3 and later:** if coming from v1.2, a one-time reinstall is required because the signing key changed. Uninstalling removes locally saved data. Updates from v1.3 onward use the new key.

## Updates

Open **Settings** and tap **Check for updates**. WalkLoop asks GitHub for the
latest release; if a newer version exists it shows the release notes and
offers to download and install it. Android always asks you to confirm the
install - nothing updates silently. The first time, Android may ask you to
allow WalkLoop to install apps; allow it once and future updates are one tap.

## How it works

- Routes: circular walking loops generated with the open Valhalla routing
  engine over OpenStreetMap paths, in different directions and shapes every
  search, so you do not always get the same routes. Distances are
  approximate (the app shows the real distance of each route).
- Weather: Open-Meteo (with MET Norway as fallback) - temperature, wind and
  rain probability for the next hours, with a simple green/amber/red
  recommendation.
- In-app walk map: Start walk opens the selected route inside WalkLoop with a live position marker when location is enabled, zoom and pan, elapsed time, and finish/cancel controls. The planned route is stored locally so an active walk can be resumed. The live position is not recorded, and updates stop when the map/app is closed or backgrounded. The route line remains available without street tiles.
- Sharing: each route can be shared (e.g. by WhatsApp) with a Google Maps
  walking link, or opened directly in Google Maps.
- Walk stories: after saving a walk or from Recent walks, preview a 1080 × 1920 PNG, share it via the Android system menu or save it and upload it in Instagram/Facebook Stories. The image contains only the date, logged distance and logged duration, not location or a GPS track. Sharing targets vary by device; nothing is posted automatically.
- Invite friends: Settings → Invite friends shares the permanent latest APK link.
- Monthly goal: set a goal in km, record walks (from a route or by hand),
  and see progress, active days and streak. Your walks and goal are stored
  only on your phone.

## Limits

- Needs internet for weather, routes and maps.
- Route distances are approximate; paths follow OpenStreetMap data, which
  may not know private shortcuts.
- The walk timer records the route distance, not step-by-step GPS.
- Android only (minSdk 26).

## Build from source

No Gradle: `bash build.sh [versionCode] [versionName]` uses `aapt2`, `javac`,
`d8`, `zipalign` and `apksigner` from Android SDK build-tools 34. Set
`ANDROID_HOME`, plus `KEYSTORE`, `KEY_ALIAS` and `KEYSTORE_PASSWORD` for
signing. The signing keystore is never part of this repository. A release must use the same signing key as the previous version to install as an update.

## Privacy

Route and weather requests send location coordinates to the relevant external services. Map tiles are loaded from OpenStreetMap. The active walk map bundles Leaflet locally (BSD license); current position is drawn on the device, with no background tracking. The existing route preview maps use the public Leaflet CDN. Walk history and monthly goals are stored locally; Android backup settings may apply.
