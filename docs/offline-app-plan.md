# Offline use in the Android app: plan

Agreed, built and published in December 2026: offline.js picks the files, android/src/Keep.java downloads and serves them, and features.js draws the stored base map. For the Android app only; the website keeps its offline copy of what was last viewed.

## Settings

| Setting | Choices |
| --- | --- |
| Forecasts | On or off. Wi-Fi only or any connection. Covers every place on the lists, the table, and custom spots. |
| Forecast maps | Regions by state/province, with Select all. Wi-Fi only or any connection. Once or twice a day. Model mix only, any start and end time: it keeps the hourly files behind the time slider, which are smaller than ready-made maps. |
| Recent snow map | On or off, the same regions, once a day. |
| Snow depth map | On or off, the same regions, once a day. |

## Behavior

- The app downloads in the background after each forecast update (about 7 AM and 7 PM Mountain time, often later), on the connection each setting allows.
- Before a setting is turned on, it shows the data it uses per month, measured from real downloads. Measured in December 2026: Colorado with everything on, about 20 MB on the phone and up to 1 GB a month, most of it the forecasts for any spot in the state twice a day; all regions, about 360 MB on the phone.
- Offline, the model menu is replaced by a note such as "Offline: model mix only"; each map shows which forecast it is from.
- The online base maps (OpenTopoMap, USGS and satellite pictures) are not stored. Offline, the snow colors show over the base map described below, or over a plain background where it was not downloaded.
- Current weather and resort terrain reports come live from other services: offline they show their last values with their times.
- The settings show the space used and a button to delete the offline data.
- Needs a new app version: Wi-Fi detection, background downloads and storage are done by the app.

## Offline base map (checked December 2026)

The snow colors can sit on an offline base map made from two open sources the page already uses:

- Roads, trails, names and ski runs from OpenFreeMap (https://openfreemap.org/, terms at https://openfreemap.org/tos/). Offline downloads in apps are allowed if:
  - each download is at most 3,000 tiles and 50 MB, so a region is split into several downloads;
  - each download is started by the user: a download the user started goes on with the screen off and after an interruption, for up to 3 days, but none starts by itself (see "When the base map downloads" below);
  - at most 4 requests at a time;
  - every request sends a User-Agent naming the app, such as "SnowStake-Android";
  - the credit "© OpenMapTiles Data from OpenStreetMap" is shown.
  Anything beyond these: ask info@openfreemap.org.
- Terrain shading and contours from the Terrain Tiles on the Registry of Open Data on AWS (https://registry.opendata.aws/terrain-tiles/). Open to download without an account and no limits are stated, but no offline permission is written either. Licensing is per source (https://github.com/tilezen/joerd/blob/master/docs/attribution.md): the page's About window has the required credits for the sources in the area it covers (US, Canada, Arctic, Mexico, oceans and global).
- As built: each region is one download of its own, started by the user, and so are the tiles close to the places on the lists. A region has roads and names to zoom 11 and terrain to zoom 10, or less where that would be more than 3,000 tiles (terrain: 1,000); within about 7 km of each place, roads and trails to zoom 14 and terrain to zoom 12, or less for very long lists. Vermont is about 15 MB plus 13 MB for the far view that every region shares; Colorado about 90 MB. For a tile it does not have, the app answers with an error that makes the map enlarge a coarser one.
- Not storable: satellite pictures (EOX Sentinel-2), OpenTopoMap and Esri styles.

## When the base map downloads

- Roads, trails, names and ski runs (OpenFreeMap): when offline use is turned on, the app asks the user to download them for the chosen regions. Every 6 months it asks again whether to refresh them; the user can also refresh them at any time from the offline menu. Each download starts only when the user agrees.
- A download the user started runs in a service with a notification (KeepService.java), so Android does not stop it when the screen turns off. What was asked for is written down: after a lost connection, a restart or Android's time limit it goes on where it stopped. One begun on Wi-Fi waits for Wi-Fi, unless the user presses "Download now without Wi-Fi".
- Terrain shading and contours: downloaded once, when offline use is first turned on, and again only if it is gone (for example after the user cleared the app's data). Terrain does not change, so it never refreshes. A region added later also needs its terrain, so that region's terrain downloads when it is added.
