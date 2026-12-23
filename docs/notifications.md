# Notifications: filtering and real latency fixes

## Watch-side filtering

The watch app has an optional filter (`Settings → Notification Filters`) that runs when a notification's
title and body arrive from the iPhone over ANCS:

- **Allowlist** — only listed iPhone bundle IDs are shown.
- **Blocklist** (default) — listed bundle IDs are hidden.
- **Content regexes** — hide notifications whose title or body matches a regex (case-insensitive).

The filter is applied before rendering, so hidden notifications never appear or vibrate on the watch. It
runs **after** the ANCS notification has already reached the watch over Bluetooth, so it changes what is
shown, not how many BLE packets the iPhone sends.

## Why grouping on the iPhone was removed

An iPhone app cannot read or intercept notifications posted by other apps, and ANCS notifications are
delivered directly from iOS to the watch. A third-party iPhone app therefore cannot batch or group other
apps' notifications before they reach the watch. `NotificationSummarizer.swift` was never called and could
not affect ANCS traffic, so it was removed.

If grouping is ever wanted, it would only make sense for notifications Galaxios itself creates (for example
low/full watch-battery alerts), but those are rare and not the source of notification storms.

## What actually reduces notification latency

1. **Fewer notifications at the source.** Turn off notifications for noisy apps, or use an iPhone Focus
   mode. Fewer ANCS packets means less BLE contention and faster delivery of the ones that matter.
2. **Turn off the watch's Wi-Fi when not needed.** Wi-Fi and Bluetooth share the 2.4 GHz radio on the
   watch; disabling Wi-Fi (and LTE if present) reduces coexistence delays.
3. **Keep the watch and iPhone close** — under about 1 metre, with line of sight where possible.
   Weak signal causes retries and connection drops.
4. **Keep the BLE link alive.** Galaxios reconnects automatically, but every reconnect delays
   notifications until the ANCS session is re-established. A periodic low-cost GATT read (for example the
   battery characteristic) can help keep an idle link from being dropped; this is a recommendation and is
   not yet implemented in this fork. The connection state machine already maintains the link while
   connected.
5. **Tune request pacing.** `REQUEST_DELAY_MS` in
   `app/src/main/java/com/watchbridge/notification/AncsNotificationPipeline.kt` is 100 ms between ANCS
   attribute requests. Lowering it (for example to 50 ms) speeds up bursts but can congest GATT; raise it
   if attributes time out or notifications arrive out of order on your hardware.
6. **Unknown apps wait for their icon.** `ICON_WAIT_MS` (3000 ms) is how long a notification from a
   previously unseen app waits for its icon to download. Once the icon is cached, later notifications do
   not wait. If you do not need icons for new apps, this is the single largest delay for first-time
   notifications.
