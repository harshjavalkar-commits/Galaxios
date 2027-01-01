# Galaxios Health

Samsung's health sensors on the watch:

- Heart rate, blood oxygen, skin temperature (not on the Galaxy Watch 4, which has no thermometer), stress and heart rate variability, and body composition.
- ECG, 30 seconds with a finger on the top button. The iPhone keeps it as a PDF you can share.
- Guided breathing for 1, 3 or 5 minutes, saved as Mindful Minutes.
- Automatic Checks (off until you turn them on): heart rate, stress and skin temperature every 15, 30 or 60 minutes and blood oxygen every two hours, with an alert when two checks ten minutes apart are off. Not for medical use.
- Overnight HRV and wrist temperature, between the bedtime and wake-up times you choose.
- Sweat loss on runs, worked out by Samsung's sensors as you go.

Galaxios sends the readings to the iPhone, which saves them in Health and keeps a history, with a widget and Siri. The iPhone can start a measurement on the watch.

**I don't take any of your data.** The app reads the sensors through Samsung's Health Sensor SDK, and the readings go only to your own iPhone. There is no account and no server, and I never get to see them. I make the app, not Samsung. See the [privacy policy](../PRIVACY.md).

It is a watch app of its own because it uses Samsung's [Health Sensor SDK](https://developer.samsung.com/health/sensor/overview.html), and Samsung lets only its partners distribute apps built with it. The SDK can't be published either, so it can't be in Galaxios itself: then Galaxios couldn't be on the releases page or be built from this code. Without Samsung's approval its sensor service also only answers apps on a watch in developer mode. So Galaxios Health isn't on the releases page: you build it yourself, for your own watch. Galaxios keeps updating as usual, opens it from its home screen (Measure), and the iPhone app shows Measure on Watch once it's there.

## Build it

1. Download the SDK from Samsung's page above and agree to its licence.
2. Put `libs/samsung-health-sensor-api-<version>.aar` from the zip here as `health/libs/samsung-health-sensor-api.aar`. The folder is ignored by git: don't publish it.
3. Run `build.ps1`. With the SDK in place it builds `health/build/outputs/apk/release/health-release.apk` too, signed with the same key as Galaxios, and `install-watch.ps1` installs it.

## Developer mode

Without Samsung's approval, its sensor service answers only on a watch in developer mode, which Samsung means for testing your own app: see [Samsung's page](https://developer.samsung.com/health/sensor/guide/developer-mode.html).

## Notes

- It measures nothing until you agree on its first screen. After updating from a version without that screen, open it once and agree, or overnight tracking stays off. Privacy in its menu shows it again and lets you withdraw. See the [privacy policy](../PRIVACY.md).
- Stress is Galaxios's own estimate from heart rate variability (RMSSD over a minute at rest). Samsung's stress score stays inside Samsung Health.
- Apple Health gets heart rate, blood oxygen, HRV (SDNN), body fat and lean body mass. It has no place for skin temperature, which stays in Galaxios.
- Body composition needs your height, weight, sex and age, which the iPhone reads from Health.
- For fitness and wellness, not for medical use. The ECG is not a medical device and can't tell you whether you have a heart condition.
