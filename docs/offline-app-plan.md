# Offline use in the Android app: plan

Agreed in December 2026, not built yet. For the Android app only; the website keeps its offline copy of what was last viewed.

## Settings

| Setting | Choices |
| --- | --- |
| Forecasts | On or off. Wi-Fi only or any connection. Covers every place on the lists, the table, and custom spots. |
| Forecast maps | Regions by state/province, with Select all. Wi-Fi only or any connection. Once or twice a day. Model mix only, fixed spans: 24, 48, 72 hours, 7 days, 15 days. |
| Recent snow map | On or off, the same regions, once a day. |
| Snow depth map | On or off, the same regions, once a day. |

## Behavior

- The app downloads in the background after each forecast update (about 7 AM and 7 PM Mountain time, often later), on the connection each setting allows.
- Before a setting is turned on, it shows the data it uses per month, measured from real downloads. Rough estimates: forecasts 100–200 MB a month; whole-map model mix 60–80 MB per download (about 2–5 GB a month); one region such as Colorado about a tenth of that or less.
- Offline, the model menu is replaced by a note such as "Offline: model mix only"; custom start and end times are unavailable and say so; each map shows which forecast it is from.
- The base map (terrain and satellite pictures) cannot be stored, as its providers' terms do not allow bulk downloads: offline, the snow colors show over a plain background with borders, ski areas and the reader's places.
- Current weather and resort terrain reports come live from other services: offline they show their last values with their times.
- The settings show the space used and a button to delete the offline data.
- Needs a new app version: Wi-Fi detection, background downloads and storage are done by the app.
