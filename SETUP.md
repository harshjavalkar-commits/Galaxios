# Setting up Galaxios

The watch app alone brings notifications, calls and music. The iPhone app is optional and adds health data, workouts with maps, weather, calendar and widgets.

## What you get

| Works over Bluetooth | Does not work |
|---|---|
| Notifications from every iPhone app | |
| Replying to iMessages and texts, one person at a time | Replying in group chats or in other apps |
| Calls: answer and talk on the watch, and call back recent calls and contacts | |
| Music: track, play/pause, skip, volume | Blood pressure and sleep stages: Samsung keeps those to its own app. ECG and blood oxygen need [Galaxios Health](health/README.md), which you build yourself |
| Camera remote, iPhone battery level and charging | Galaxy Wearable features, such as its watch face store |
| Reconnecting by itself | |
| Steps, distance, floors, heart rate and sleep times, with the iPhone app | |
| Watch battery, steps and training widgets, with the iPhone app | |
| Workouts with GPS, maps, graphs, splits and records | Uploading to Strava by itself: export a workout as GPX and upload that |
| Weather, calendar and reminders on the watch, with the iPhone app | |
| Find the iPhone from the watch, and the watch from the iPhone | |
| Do Not Disturb on the watch following an iPhone Focus | The other way round: iOS lets no app change a Focus |
| Live view of the iPhone's camera | Opening the camera while the iPhone is locked: you tap a notification first |

Apps on the watch use the watch's own Wi-Fi or LTE for internet, not the iPhone's connection.

## 1. Set up the watch with your Android phone

Skip this if the watch already shows a watch face. No Android phone? See [below](#no-android-phone).

1. Set up the watch in Galaxy Wearable (on a Pixel Watch, in the Pixel Watch app).
2. On the watch, connect to your Wi-Fi and sign in to your Google account.

Then **turn off Bluetooth on the Android phone**, and keep it off while you pair the iPhone. The watch can't be seen by the iPhone while it is connected to another phone. Don't press Reset or Disconnect in Galaxy Wearable or the Pixel Watch app: that can erase the watch.

### No Android phone?

You can skip the phone setup on the watch itself. A user found this ([#5](https://github.com/sherifrahim/galaxios/issues/5)), and another did the same on a Galaxy Watch8 with Wear OS 6 ([#11](https://github.com/sherifrahim/galaxios/issues/11)).

1. On the watch's welcome screen, tap the **Wear icon** about 5 times.
2. Then hold the same icon for 3 to 4 seconds. The watch skips to its home screen.
3. Connect the watch to your Wi-Fi in its **Settings**, and go on with step 2.

The watch's time zone may be wrong after this. `install-watch.ps1` in step 2 sets it to the computer's.

If it doesn't work on your watch, borrow an Android phone for the first setup.

**Want apps from the Play Store?** A watch set up this way can't add a Google account, so it has no Play Store. If you can borrow an Android phone once, set the watch up with that instead: sign in to Google, install the apps you want on the watch (Strava or Spotify, for example) and sign in to them. Then install Galaxios and pair the iPhone as below. The apps keep working over the watch's own Wi-Fi. The Watch8 user in [#11](https://github.com/sherifrahim/galaxios/issues/11) uses it like this; notifications work, but call audio didn't reach the watch for them, and we don't know why yet.

## 2. Install the app on the watch

Download this project (**Code > Download ZIP** on GitHub) and unpack it. Put `Galaxios.apk` from the [releases page](https://github.com/sherifrahim/galaxios/releases/latest) in the same folder, or build it with `build.ps1`. The computer also needs `adb`, from Google's [platform-tools](https://developer.android.com/tools/releases/platform-tools) or Android Studio.

Open PowerShell in this folder and run:

```powershell
powershell -ExecutionPolicy Bypass -File .\install-watch.ps1
```

To update from version 1.1, run it again: in that version, opening Settings on the watch closes the app, so it can't update itself. From 1.2 on, updates are on the watch under **Settings > Software Update**.

The script is for Windows. On Linux, see the notes in [#11](https://github.com/sherifrahim/galaxios/issues/11).

It says what to tap on the watch, installs `Galaxios.apk`, allows Bluetooth, notifications and calls, and exempts the app from battery saving.

Then, on a Galaxy Watch, check Samsung's own list on the watch: **Settings > Battery > More battery settings > Sleeping apps**. Galaxios must not be in it. A Pixel Watch has no such list.

## 3. Pair the iPhone

1. On the watch, in Galaxios: **Get Started**, then **Connect**, then **Start Pairing**. Wait for "Ready to Pair".
2. On the iPhone: **Settings > Bluetooth**, tap **Galaxios**, then **Pair**. Allow notifications if it asks.
3. Tap the **ⓘ** next to Galaxios and turn on **Share System Notifications**. For replies, contacts and recent calls on the watch, turn on **Sync Contacts** and **Show Notifications** there too, if your iPhone lists them.
4. For calls, tap the watch in that Bluetooth list once more. After pairing the iPhone may list it under the watch's own name, such as **Galaxy Watch** or **Pixel Watch**, instead of Galaxios. The iPhone drops calls from the watch now and then (out of range, a restart) and only reconnects them when you tap it there again. The watch tells you when that happens. Until then, calls still ring on the watch, but answering takes the call on the iPhone.

Test it with the iPhone locked: send yourself a message, then have someone call you.

## 4. Record health data

On the watch, in Galaxios: **Health**, then turn on **Record health**. It records from then on; it can't read what Samsung Health stored earlier. The data stays on the watch for up to 30 days, until the iPhone app collects it.

For workouts, open the **Workout** app on the watch, pick one and press start. Outdoor ones wait for GPS first. They work without the iPhone nearby and move over when it's back.

## 5. The iPhone app (optional)

It shows the watch's battery, status and health data, and your workouts with maps and graphs. It saves steps, distance, floors, heart rate, sleep and workouts to Apple Health, and has widgets for the Home Screen and Lock Screen.

### Install it the first time

You need a Windows PC for this, once.

1. Install [Impactor](https://github.com/claration/impactor/releases) (`Impactor-windows-x86_64-setup.exe`), a free and open-source app. It also needs iTunes, for Apple's drivers.
2. Connect the iPhone with a cable, unlock it and tap **Trust**.
3. In Impactor, sign in with your Apple ID and open `Galaxios.ipa`. **Tick Auto Refresh**, leave the other options as they are, and install it. If it says an **Application Group** is not available, click **OK**, go back and install again: the second try works.
4. On the iPhone, turn on **Settings > Privacy & Security > Developer Mode** and restart when asked. Then allow your Apple ID under **Settings > General > VPN & Device Management**.

**If signing in fails with error 503** (seen with Impactor 2.7.3 in December 2026): it isn't your password. Impactor's sign-in server gives Apple a name that Apple refuses, and Impactor has no setting to change it. Install Galaxios with BariStore instead, as in the next section. On iOS 27 that needs no PC. In its step 3, leave **App ID** on **New App ID**, since there is no Galaxios to replace yet. Apple Health may stay unavailable in a copy installed this way; the rest works without it.

With a free Apple ID, Apple lets an app run for 7 days. Auto Refresh renews it when the iPhone is connected to the PC and Impactor is running. Your data stays either way. You can have 3 such apps at a time.

### Update it without the PC

[BariStore](https://github.com/barismd/BariStore) installs and renews apps on the iPhone itself. It's free and open source, and runs inside a-Shell mini, an app from the App Store. So it can't expire itself and doesn't use one of your 3 apps. On iOS 27 it needs no PC at all. Since version 1.7.0 it also runs on iOS 17.4 to 26, with a [pairing file made once on a computer](https://github.com/barismd/BariStore/blob/main/docs/pairing.md#below-ios-27-a-file-from-a-computer); I haven't tried that. The other way there is [SideStore](#ios-26-or-older-sidestore).

Tried on 23 December 2026 with BariStore 1.6.5 and iOS 27.3: it updated Galaxios to 1.6.1 and renewed it, and the data, Apple Health and the widget stayed. It's a young project, so parts of this may change.

**1. Let the iPhone reach itself.** The app **Clash Mi** does this with a small profile. You don't need a server.

1. Install [Clash Mi](https://apps.apple.com/app/id6744321968) from the App Store. Next to **My Profiles**, tap **+ > Add Profile Link**, paste this and tap the check mark. It only sends the address 10.7.0.1 back to your iPhone; everything else goes on as before:
   ```
   https://raw.githubusercontent.com/barismd/BariStore/107304df84ff4c1077a414b704ca91b1479a9bc1/docs/loopback.yaml
   ```
2. Leave the mode on **Rule**, turn on the switch at the top and allow the VPN. It has to run whenever an app is installed or renewed, and the iPhone has to be on Wi-Fi.

**2. Install BariStore.** Get [a-Shell mini](https://apps.apple.com/app/id1543537943) from the App Store, open it, paste this and press return:

```
curl -fsSL https://barismd.github.io/BariStore/install.sh | sh
```

Then type `baristore`. Allow it to use the local network. It takes you through the rest:

- **Pairing:** start it, then go to **Settings > Privacy & Security > Developer Mode** and tap **Pair with BariStore**. The code to type is in the small floating window.
- **Signing in:** use the **same Apple ID** as in Impactor, so that it updates the Galaxios you have.

**3. Install Galaxios from it.** Under **Options > Sources**, add `https://raw.githubusercontent.com/sherifrahim/galaxios/main/apps.json`. Then search for Galaxios under **Featured**, open **Advanced** and change two things before you tap **Install**:

- **App ID:** choose **Its own App ID**, which says that it replaces Galaxios. **Don't leave it on New App ID** if Galaxios is on the iPhone already: you would get a second, empty one.
- **Use main profile:** turn it off, so the widget keeps its own App ID.

If it asks to revoke a certificate, a free Apple ID has no room for another one. Apps signed with the old one may stop opening until you install them again, and this can't be undone.

**4. Let it renew by itself.** In the iPhone's **Shortcuts** app, tap **+**, then **Edit**, and add these actions in this order:

1. **Set VPN**, set to **Connect** and **Clash Mi**
2. **Wait**, set to 10 seconds
3. **Execute Long Command**, the one from a-Shell mini, with the command `baristore refresh`
4. **Show Notification**. It fills in the result of the command by itself.
5. **Set VPN**, set to **Disconnect** and **Clash Mi**, if you don't want the VPN on all the time

Tap play once to try it. It should say "1 app refreshed, valid for 7 days." Then add **Automation > Time of Day** to the same shortcut, with a time when the iPhone is at home on Wi-Fi and **Repeat** on **Every Day**. Leave **Enabled** on.

**From then on**, new versions of Galaxios show up in BariStore under **My Apps > Updates**. Don't use Impactor for Galaxios any more: it would sign it with another certificate. To turn its **Auto Refresh** off, click its icon next to the Windows clock, then **Auto-Refresh Apps > Galaxios > Forget App**.

If **Apple Health** can't be turned on afterwards, Apple hasn't allowed it for your copy yet. Installing Galaxios with Impactor first, as above, takes care of that.

### iOS 26 or older: SideStore

**At the moment, new sign-ins in SideStore fail** with error -20970 ("Your account information was entered incorrectly"), even with the right password. Apple changed something on 25 December 2026, and [SideStore has no fix yet](https://github.com/SideStore/SideStore/issues/1861). Use BariStore, above, until it does.

[SideStore](https://sidestore.io) does the same, but it's an app you have to renew as well, and it counts as one of the 3. If it misses its own renewal, it stops opening ("No Longer Available") and has to be installed again. You need the PC to put it on the iPhone. Tried in December 2026 with SideStore 0.7.0-alpha and iOS 27.2.

Set up **Clash Mi** first, as in step 1 above. If you use the older app **Clash** with a module, turn it off: it stopped sending 10.7.0.1 back in December 2026.

**1. Install SideStore.** Download its `.ipa` from [sidestore.io](https://sidestore.io) and install it with Impactor, like Galaxios above. Then, in Impactor's **Utilities**, turn on **Use Remote Pairing (17.4+)** and choose **Install Pairing** for SideStore. Allow SideStore under **VPN & Device Management** on the iPhone and open it.

**2. Connect it.** In SideStore, under **Settings > Connection Config**, turn **Use Local VPN** off, enter the Device IP `10.7.0.1` and the RemotePair Port `49152`, and tap **Confirm**. Close SideStore in the app switcher and open it again. **Settings > Health Check** should now be green. If the iPhone isn't reachable, restart it and connect Clash Mi again.

**3. Sign in** with the **same Apple ID** as in Impactor, so that it updates the Galaxios you have.

- **If you get error 503**, Apple is refusing the name SideStore gives itself ([known problem](https://github.com/SideStore/SideStore/issues/1745)). Under **Settings > User Customizations**, turn **On-Device Anisette** off. Under **Anisette Client Configuration**, enter the two lines below and tap **Save Overrides**. Then tap **Reset adi.pb**, keep the header customizations, choose **jkcoxson** under **Settings > Anisette Servers**, restart SideStore and sign in again. That server belongs to the developer of LocalDevVPN, not to Apple. Apple then lists a MacBook Pro among your devices: leave it there.
  ```
  <MacBookPro13,3> <Mac OS X;26.6;25F84> <com.apple.AuthKit/1 (com.apple.akd/1.0)>
  ```
  ```
  akd/1.0 CFNetwork/811.5.4 Darwin/16.7.0
  ```
- **It asks to revoke the old certificate.** With a free Apple ID it has to. Apps you installed with Impactor or AltServer may stop opening until you install them again, and this can't be undone.
- **Then tap Revoke and Resign Now.** SideStore closes. Open it again and sign in once more: it signs you out the first time after this.

**4. Add Galaxios.** Under **Sources**, add `https://raw.githubusercontent.com/sherifrahim/galaxios/main/apps.json` and install Galaxios from there. If it asks about extensions, choose **Keep App Extensions (Register App ID for Each Extension)**: that's the widget.

**5. Let it renew by itself.** Make the shortcut from step 4 above, but with **Refresh All Apps** from SideStore instead of **Execute Long Command** and **Show Notification**. Tap the arrow next to it and turn **Show When Run** off. If you disconnect the VPN at the end, add a **Wait** of about 75 seconds before that. On older iOS versions, make the shortcut first and then run it from the **Automation** tab, with **Run Immediately**. You can see every run under **Settings > View Refresh Attempts** in SideStore.

New versions show up under **My Apps**, where you tap **Update**.

### Set it up

1. Open Galaxios, allow Bluetooth, and turn on **Apple Health** at the bottom.
2. Add the widget: hold the Home Screen, tap **Edit > Add Widget** and search for Galaxios.
3. In the **Watch** tab, turn on what you want on the watch: **Weather** and **Calendar and Reminders**. Allow notifications there too, for Find iPhone and the battery and goal alerts. Your daily step goal is there as well, and shows on the watch. Weather sends your location, rounded to about a kilometre, to Open-Meteo.com.
4. To silence the watch with the iPhone: **Settings > Focus**, pick a Focus, **Add Filter > Galaxios**. To find the watch, say "Find my watch with Galaxios" to Siri, or add the control in Control Centre (iOS 18 and newer).

Don't swipe the app away in the app switcher: iOS then stops it from updating in the background until you open it again.

Your iPhone counts steps too. Apple Health doesn't add the two together: to prefer the watch, put Galaxios first in **Health > Steps > Data Sources & Access > Edit**.

### Don't want to install an iPhone app? Use a website

If you'd rather not sideload anything on the iPhone, there's a way to do this yourself: [Galaxios Webpage](https://github.com/mokshchaudhary/Galaxios-Webpage) by mokshchaudhary ([#10](https://github.com/sherifrahim/galaxios/issues/10)). It's a website that reads the watch over Bluetooth, in Safari. So there's nothing to sideload on the iPhone and nothing to renew every 7 days. The watch app from step 2 is still needed.

It shows steps, heart rate, sleep and workouts, rings the watch and manages its apps. It can also pass the data to Apple Health through a shortcut you make once, which needs iOS 27 and Apple Intelligence. You can look around in the [demo](https://mokshchaudhary.github.io/Galaxios-Webpage/?demo) first, without a watch.

1. Pair the iPhone (step 3) and turn on **Record health** on the watch (step 4).
2. Install [beacio](https://apps.apple.com/app/id6761301368) from the App Store. Safari can't use Bluetooth without it.
3. Open the [website](https://mokshchaudhary.github.io/Galaxios-Webpage/) in a normal Safari tab, not from a Home Screen icon. Allow beacio there. Allowing it for this one website is enough.
4. Tap **Connect Your Watch**.

Good to know:

- **It isn't part of Galaxios.** We read its connection code: it has no server and sends your data nowhere. It has been tested by one person so far, its author, on a Galaxy Watch4. It can change without us. Questions about it go to [its own page](https://github.com/mokshchaudhary/Galaxios-Webpage/issues).
- **It only updates while it's open.** Widgets, weather, calendar, the camera and everything else in the background still need the iPhone app.
- **Save a backup now and then.** Safari can clear its data if you don't open it for about a week.
- **Using the iPhone app too?** That works, but let only one of them write to Apple Health, or you get everything twice.

## Using the watch with your Android phone too

On the watch, in Galaxios, tap the button with the two arrows, then **Use Android** to confirm. The iPhone stays connected but goes quiet: no notifications, Galaxios call screens or music from it. **Switch to iPhone** brings them back at once, without pairing. The Galaxios tile has the same button.

The Android phone connects through Galaxy Wearable as usual. The switch doesn't turn that connection on or off.

## On the watch

- **Tiles:** swipe left from the watch face and add Activity, Today, Now Playing, Rest Timer or iPhone.
- **Watch face:** steps, heart rate, the iPhone's battery, the weather and the next event can be shown on faces with room for them.
- **The iPhone's battery:** at the top of Galaxios, on the iPhone tile and on the watch face, with a bolt while it charges. The watch asks the iPhone app whether it is charging when you open Galaxios or the tile. Without the iPhone app it can only tell from the level going up, so the bolt comes a few minutes late.
- **Quiet an app:** Galaxios > **Settings > Notifications > Apps**. An app is listed once it has sent something.
- **Reply:** open a message from the Messages app and tap **Reply**. The watch needs the sender in the contacts it copied from the iPhone; open **Phone** in Galaxios to bring them up to date.
- **Phone:** your recent calls and contacts. Tap one to call it through the iPhone, with the sound on the watch. Contacts are copied again at most once a day, or when you tap **Update from iPhone**.
- **Share:** sends what you copied on the watch, a screenshot or a recording to the iPhone. From the iPhone, use **Share with Watch** in the Galaxios app, or the **Send Text to Watch** and **Send File to Watch** actions in Shortcuts (with **Get Clipboard** before it, the first one sends the iPhone's clipboard). Photos arrive in the watch's Gallery, other files in its Downloads, and text on its clipboard.
- **Apps and watch faces:** on the iPhone, tap **File** under **Share with Watch** and pick a Wear OS app or watch face (an `.apk` file, up to 16 MB). The watch shows **Install?**; tap it, and allow Galaxios to install apps the first time.
- **Voice:** tap **Remind Me** and say what and when, like "call Omar tomorrow at 5". It goes to Reminders on the iPhone (turn on **Calendar and Reminders** in the iPhone app first). **Record** makes a voice memo, which goes to Files on the iPhone.
- **Favourites tile:** long-press the watch face, add tiles, and pick **Favourites**. It shows the people you call most, once **Phone** has brought your recent calls over.
- **Morning summary:** the first time you look at the watch after 4 AM, a card with the weather, your first event, your sleep, the iPhone's charge and, if it's on, the day's verse. Turn it off under **Settings > Alerts**.
- **Islamic (opt-in):** in Galaxios on the iPhone, **Watch > Islamic** turns on the verse of the day and prayer times. Then long-press the Home Screen or the Lock Screen, tap **Edit > Add Widget**, find Galaxios and add **Verse of the Day** or **Prayer Times**. Long-press a verse widget and tap **Edit Widget** for its style, script and colours.
- **Shortcuts:** in Galaxios on the iPhone, **Watch > Shortcuts on Watch**, type the names of the shortcuts you want, exactly as they are in the Shortcuts app. They show under **Shortcuts** on the watch. One runs straight away while Galaxios is open on the iPhone; otherwise the iPhone shows a notification, and tapping it runs the shortcut. That's the most iOS allows an app.
- **Camera:** tap **PHOTO** at the top to switch to **VIDEO**. Videos are saved to Photos on the iPhone, with sound if you allow the microphone.

## Battery

Contacts, replies and sharing only use Bluetooth while you use them. The watch and the iPhone talk about 8 times a second when there is nothing to send, instead of the usual 33, and more often only for the camera picture. The watch's processor sleeps between messages, and during a workout too: the sensors collect by themselves and hand over what they have when you look, at every kilometre, or when their memory is full. The iPhone app is only woken when the watch has something new, at most every two minutes for health data.

## If something goes wrong

- **The iPhone doesn't list Galaxios:** check that the Android phone's Bluetooth is off and the watch says "Ready to Pair". Turn the iPhone's Bluetooth off and on. If it still isn't there, install the free **nRF Connect** app on the iPhone, scan, and connect to Galaxios once from there.
- **Connected, but no notifications:** turn on Share System Notifications (step 3.3).
- **Pairing fails or loops:** forget Galaxios on the iPhone and the iPhone on the watch, then pair again.
- **Notifications or calls don't reach the watch after installing:** run `install-watch.ps1` again. The watch can lose a permission during the install; from 26 December 2026 on, the script checks for that.
- **"Calls ring on the iPhone only" on the watch:** on the iPhone, open **Settings > Bluetooth** and tap the watch, **Galaxy Watch** or **Pixel Watch** (step 3.4).
- **Stops after a while:** check Sleeping apps again (step 2).
- **A crossed-out phone on the watch face:** that is the Android phone the watch was set up with, not the iPhone. In the watch's **Settings**, under **Advanced > Status indicators**, choose the option that slides them in and out: they then show for a moment only. This goes for the charging and Do Not Disturb icons too.
- **Anything else:** with the watch still connected to this PC, save a log and read it before sharing it, because it can contain notification text:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" logcat -d -s MainActivity WatchBridgeService BleAdvertiser ConnStateMachine BleConnectionManager WatchCalls AndroidRuntime > log.txt
```

## Updating the watch app

On the watch: **Galaxios > Settings > Updates**. It downloads the newest release over Wi-Fi and asks you to confirm. Or put the new `Galaxios.apk` in the folder and run `install-watch.ps1` again. The pairing is kept both ways.

An app you built yourself is signed with your own key, so a release can't be installed over it. Build again to update.
