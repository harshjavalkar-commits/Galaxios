# Galaxios Health

Samsung's health sensors on the watch:

- Heart rate, blood oxygen, skin temperature, stress and heart rate variability, and body composition.
- ECG, 30 seconds with a finger on the top button. The iPhone keeps it as a PDF you can share.
- Guided breathing for 1, 3 or 5 minutes, saved as Mindful Minutes.
- Overnight HRV and wrist temperature, between the bedtime and wake-up times you choose.
- Sweat loss on runs, worked out by Samsung's sensors as you go.

Galaxios sends the readings to the iPhone, which saves them in Health and keeps a history, with a widget and Siri. The iPhone can start a measurement on the watch.

It is a watch app of its own because it uses Samsung's [Health Sensor SDK](https://developer.samsung.com/health/sensor/overview.html), and Samsung lets only its partners distribute apps built with it. The SDK can't be published either, so it can't be in Galaxios itself: then Galaxios couldn't be on the releases page or be built from this code. Without Samsung's approval its sensor service also only answers apps on a watch in developer mode. So Galaxios Health isn't on the releases page: you build it yourself, for your own watch. Galaxios keeps updating as usual, opens it from its home screen (Measure), and the iPhone app shows Measure on Watch once it's there.

## Build it

1. Download the SDK from Samsung's page above and agree to its licence.
2. Put `libs/samsung-health-sensor-api-<version>.aar` from the zip here as `health/libs/samsung-health-sensor-api.aar`. The folder is ignored by git: don't publish it.
3. Run `build.ps1`. With the SDK in place it builds `health/build/outputs/apk/release/health-release.apk` too, signed with the same key as Galaxios, and `install-watch.ps1` installs it.

## Turn on Health Platform's developer mode

Without Samsung's approval, its sensor service talks only to apps on a watch in developer mode. On the watch, open **Settings > Apps > Health Platform** (or **Health Sensor Service**), and tap the title at the top quickly about ten times, until **[Dev mode]** shows under it. Newer versions show a Developer mode switch instead.

## Notes

- Stress is Galaxios's own estimate from heart rate variability (RMSSD over a minute at rest). Samsung's stress score stays inside Samsung Health.
- Apple Health gets heart rate, blood oxygen, HRV (SDNN), body fat and lean body mass. It has no place for skin temperature, which stays in Galaxios.
- Body composition needs your height, weight, sex and age, which the iPhone reads from Health.
- For fitness and wellness, not for medical use. The ECG is not a medical device and can't tell you whether you have a heart condition.
