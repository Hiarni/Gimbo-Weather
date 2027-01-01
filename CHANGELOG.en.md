<div align="center">

<img src="https://cdn.jsdelivr.net/gh/twitter/twemoji@14.0.2/assets/svg/1f1e9-1f1ea.svg" width="18" alt="DE"> <a href="CHANGELOG.md">Deutsch</a> &nbsp;·&nbsp; <img src="https://cdn.jsdelivr.net/gh/twitter/twemoji@14.0.2/assets/svg/1f1ec-1f1e7.svg" width="18" alt="GB"> <b>English</b>

<img src="docs/icon.png" width="72" alt="Gimbo Weather">

# Changelog

**Everything new in Gimbo Weather, latest version first.**

[README](README.en.md)

</div>

## 1.3.0

- Settings › Reliability now names the reason when your phone has loaded nothing in the background for a while: offline, with times on Android 16 and later, or stopped by the phone. It adds the right advice, on Xiaomi phones with a button to autostart

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-en-3.svg" alt="3 bug fixes – Show list"></picture></summary>

<br>

| Area | What is better now |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Reliability-22C55E?style=flat-square" alt="Reliability"></picture> | After a long gap the last bar is only full once the app has really loaded again. Opening the app used to be enough |
| <picture><img src="https://img.shields.io/badge/Reliability-22C55E?style=flat-square" alt="Reliability"></picture> | The page no longer suggests setting the battery to “Unrestricted” when it already is |
| <picture><img src="https://img.shields.io/badge/Display-8B5CF6?style=flat-square" alt="Display"></picture> | With very large text the labels of the bottom bar are fully readable again |

</details>

## 1.2.1

- Two phones can back up to the same folder: it no longer gains another file every day, and if places vanish on one phone, its previous state is kept

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-en-2.svg" alt="2 bug fixes – Show list"></picture></summary>

<br>

| Area | What is better now |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | If you leave Android's update prompt and try again later, it now works. Until now, “Update” did nothing in that case |
| <picture><img src="https://img.shields.io/badge/Backup-14B8A6?style=flat-square" alt="Backup"></picture> | If storage is full while restoring a backup, the warning stays, and the app saves once there is room again |

</details>

## 1.2.0

- New phone or app reinstalled: “Restore backup” is right on the start screen. Your places and settings are back at once, without adding a place first

## 1.1.2

- Maps load faster: radar and satellite arrive at the same time instead of one after the other, and the previous satellite image stays until the new one is there
- Storms appear at once: the list and tracks from last time show as soon as you open them and stay available offline

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-en-10.svg" alt="10 bug fixes – Show list"></picture></summary>

<br>

| Area | What is better now |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Map-10B981?style=flat-square" alt="Map"></picture> | The time on the satellite image always matches the image shown. Until now it was ten minutes too recent half of the time |
| <picture><img src="https://img.shields.io/badge/Storms-8B5CF6?style=flat-square" alt="Storms"></picture> | If a storm stays open for a long time, the map fetches a fresh satellite image when you return |
| <picture><img src="https://img.shields.io/badge/Places-F59E0B?style=flat-square" alt="Places"></picture> | A new place shows its weather right away and no longer waits for warnings and air quality |
| <picture><img src="https://img.shields.io/badge/Widgets-EC4899?style=flat-square" alt="Widgets"></picture> | The radar widget now shows clouds beneath the rain in East Asia and Australia too |
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | Automatic updates wait until the app is closed instead of ending it while you use it |
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | If the connection drops during an automatic update, the app tries again the same day |
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | A cancelled earlier installation no longer shows up as an error of the new one |
| <picture><img src="https://img.shields.io/badge/Backup-14B8A6?style=flat-square" alt="Backup"></picture> | After restoring a backup, “My location” means where you are now. If the permission is missing, the app asks for it |
| <picture><img src="https://img.shields.io/badge/Backup-14B8A6?style=flat-square" alt="Backup"></picture> | If most places are suddenly missing from the daily backup, the previous one stays in the folder with its date |
| <picture><img src="https://img.shields.io/badge/Backup-14B8A6?style=flat-square" alt="Backup"></picture> | If storage is full, the app says that the restored backup was not saved |

</details>

## 1.1.1

- The colour scale of the temperature map is right: 0° now sits below the colour the map shows at 0°

## 1.1.0

- Map for on the go: rain, wind, temperature and pressure for 48 hours around the selected place, even offline. Radar and satellite can be added before you leave
- Quiet hours: at night only severe weather and storm warnings come through, plus whatever you allow, and everything is fresh when you get up
- Reliability: shows when the app last checked in the background and leads to the right setting if your phone holds it back

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-en-3.svg" alt="3 bug fixes – Show list"></picture></summary>

<br>

| Area | What is better now |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Map-10B981?style=flat-square" alt="Map"></picture> | The map shows its images even when the phone is out of storage or its cache was cleared |
| <picture><img src="https://img.shields.io/badge/Battery-22C55E?style=flat-square" alt="Battery"></picture> | In the background the app only loads what is needed: less data, especially with several places and dry weather |
| <picture><img src="https://img.shields.io/badge/Battery-22C55E?style=flat-square" alt="Battery"></picture> | Rain and snow on the home page rest in battery saver mode |

</details>

## 1.0.0

- Route weather: pick start, destination and departure; the map shows where rain, snow, ice or gusts are waiting, and when leaving would be better
- How certain is the forecast? 51 model runs show the possible range for each of the 15 days
- Cloud film: play the satellite image of the last six hours
- Live wallpaper: the landscape on your home screen follows time and weather, with the day arc if you like
- Rain countdown on the lock screen: counts until the rain starts or stops
- New notices for frost, heat and high pollen, each pollen type selectable
- Sea and lakes: water temperature and waves at the coast, temperature of 77 lakes around the Alps
- Share the weather as a picture: landscape with day arc and five days
- Quick settings tile, and shortcuts on the app icon to radar, route, storms and places

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-en-4.svg" alt="4 bug fixes – Show list"></picture></summary>

<br>

| Area | What is better now |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Forecast-0EA5E9?style=flat-square" alt="Forecast"></picture> | Rain, gusts and weather icons now sit at the right hour. They used to appear one hour late, on the map too, and quarter-hour rain outside the Alps 15 minutes late |
| <picture><img src="https://img.shields.io/badge/Forecast-0EA5E9?style=flat-square" alt="Forecast"></picture> | A few drops no longer count as the start of rain, and a single dry quarter hour no longer counts as its end |
| <picture><img src="https://img.shields.io/badge/Notices-F59E0B?style=flat-square" alt="Notices"></picture> | Every place gets its own notices, and they disappear when you remove it |
| <picture><img src="https://img.shields.io/badge/Display-8B5CF6?style=flat-square" alt="Display"></picture> | Clock and battery stay readable in the live map style when you scroll down in light mode |

</details>

## 0.1.1

- New icon and banner in the style of the Gimbo family
- Place search also finds places by their German name when the phone uses another language, big places first

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-en-5.svg" alt="5 bug fixes – Show list"></picture></summary>

<br>

| Area | What is better now |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | On the first update the app asks for permission first and then continues by itself instead of stopping |
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | The update check retries after a hiccup and names the reason instead of always saying "Can't reach GitHub" |
| <picture><img src="https://img.shields.io/badge/Weather-0EA5E9?style=flat-square" alt="Weather"></picture> | If a side source doesn't respond (air, warnings, last year), the forecast still appears within seconds |
| <picture><img src="https://img.shields.io/badge/Widgets-F59E0B?style=flat-square" alt="Widgets"></picture> | The date in the clock widget follows the phone's language even if the app uses another one |
| <picture><img src="https://img.shields.io/badge/Map-10B981?style=flat-square" alt="Map"></picture> | After the clock is set back, radar, storms and aurora refresh on time again |

</details>

## 0.1.0

- Home page with a day arc over a landscape that follows time and weather; drag the arc to see later hours
- Three looks: "Sonder", "Calm cards" and "Live map", plus light, dark and your own photo
- Map with radar and forecast, satellite, daily photo, lightning, wind, temperature and pressure in high resolution
- Cyclones worldwide with their track on the satellite image, plus an archive of the strongest storms
- 15 days, rain by the quarter hour, air quality, pollen, mountain weather with snow line and comparison of weather models
- Advice for the day: clothing, airing, best times, comparison with yesterday and a year ago
- Travel view: several places side by side, the nicest marked for each day
- Notices for severe weather, rain, lightning nearby, storms, aurora and golden hour, each with its own switch
- Nine widgets, adjustable one by one
- Backup by hand and daily, signed updates straight from GitHub
