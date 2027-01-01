# Privacy policy

English | [简体中文](PRIVACY.zh-CN.md)

For Galaxios (watch and iPhone) and Galaxios Health (watch). Last changed on 30 December 2026.

**In short:** your data stays on your own watch and iPhone. There is no account, no server, no ads and no tracking, and the developer never receives your data.

Galaxios is made by Sherif Rahim, an individual developer, with [other contributors](https://github.com/sherifrahim/galaxios/graphs/contributors). It has nothing to do with Samsung or Apple.

## Galaxios Health

Galaxios Health reads the watch's health sensors through the Samsung Health Sensor SDK. It measures nothing until you agree on its first screen.

| What | When | What for |
| --- | --- | --- |
| Heart rate and the time between beats | When you start a measurement or guided breathing | Your heart rate, HRV and a stress estimate |
| Blood oxygen | When you start a measurement | Your blood oxygen |
| Skin temperature | When you start a measurement | Your skin temperature |
| ECG, 30 seconds | When you start a measurement | A recording you can keep as a PDF |
| Body composition | When you start a measurement | Body fat, muscle and water. It also needs your height, weight, sex and age, which you enter on the watch or let the iPhone read from Apple Health |
| Heart rate, time between beats, skin temperature and blood oxygen by themselves | Only if you turn on Automatic Checks, at the interval you choose | The same readings, and an alert on the watch when two in a row are off |
| Heart rate, time between beats and skin temperature overnight | Only if you turn on Overnight, between the hours you choose | Your overnight HRV and wrist temperature |
| Sweat loss, with your step count | While you record a run | How much water you lost |

**Where it goes.** Galaxios Health hands the readings to Galaxios on the same watch, which sends them to your own iPhone over Bluetooth. The iPhone app shows them, and saves them to Apple Health if you allow that. Nobody else gets them: they aren't sold, shared, or used for ads, profiling or research.

**What is kept, and where:**

- **On the watch:** the last reading of each kind, your body profile and, until the morning, the night being recorded.
- **On the iPhone:** the last 600 readings, and your ECGs as PDFs in Files › Galaxios › ECG. They are part of your iPhone's backup if you make one.
- **In Apple Health:** what you allowed. Apple's privacy policy covers it there.

**Changing your mind.** On the watch, open Galaxios Health › Privacy › Withdraw. It stops measuring, also overnight, and deletes what it keeps on the watch. Delete readings and ECGs on the iPhone in Galaxios or Files, and in Apple Health under Health › Sharing › Apps. Removing an app deletes everything that app keeps.

**Not a medical device.** The readings are for fitness and wellness. They can't diagnose, treat or prevent any disease, and the ECG can't tell you whether you have a heart condition.

Galaxios Health is provided by Sherif Rahim, not by Samsung Electronics Co., Ltd. Samsung isn't responsible for its privacy or any other practices.

## Galaxios

The watch and the iPhone talk directly to each other over Bluetooth, or over your own Wi-Fi for songs. That's how notifications, calls, contacts, messages, calendar, reminders, steps, sleep, workouts and shared files travel. The iPhone asks before Galaxios can use your location, calendar, reminders, Bluetooth or Health, and whether the watch may read your contacts. You can take each of these back in Settings.

These are the only things that go online:

- **App icons:** the watch asks Apple's App Store for the icon and name of an app it doesn't know yet.
- **Updates:** the watch asks GitHub whether there is a new version.
- **Weather, if you turn it on:** the iPhone sends your location, rounded to about a kilometre, to [Open-Meteo](https://open-meteo.com/en/terms), and asks Apple for the name of the place.
- **Verse of the day, if you turn it on:** the iPhone asks [AlQuran Cloud](https://alquran.cloud) for that verse. Prayer times are worked out on the iPhone.
- **Google Health, if you set it up for a Pixel Watch:** the iPhone gets your health data from your own Google account, with a sign-in only you have.

These services see your IP address, as with any website, but nothing else about you from Galaxios, and never your readings.

## Your rights

Laws such as the GDPR, the CCPA and China's PIPL give you rights over your data: to see it, correct it, take it with you or delete it. Because it is only on your own devices, you can do all of that yourself, and the developer has nothing to hand over or delete.

Galaxios isn't meant for children under 16.

## Questions and changes

Ask in an [issue on GitHub](https://github.com/sherifrahim/galaxios/issues). Issues are public, so leave out health data and anything personal.

If this policy changes, the date at the top changes with it, and [the history](https://github.com/sherifrahim/galaxios/commits/main/PRIVACY.md) shows how. If Galaxios Health ever uses your data in a new way, it asks for your consent again first.
