# Pixel Watch data from Google Health

Wear OS lets other apps on a Pixel Watch read heart rate and activity, but not blood oxygen, heart
rate variability, skin temperature or sleep stages. The watch sends those to Google's cloud, and
Galaxios on the iPhone can fetch them from there with the
[Google Health API](https://developers.google.com/health/about), then save them to Apple Health. ECGs go into Galaxios itself.

What it copies:

| Google Health | Apple Health |
|---|---|
| Sleep, with light, deep, REM and awake stages | Sleep (Core, Deep, REM, Awake, In Bed) |
| Blood oxygen during sleep | Blood Oxygen |
| Heart rate variability (RMSSD) | Heart Rate Variability (Health calls it SDNN; RMSSD reads a little different) |
| Resting heart rate, daily | Resting Heart Rate |
| Breathing rate, daily | Respiratory Rate |
| Cardio fitness (VO2 max), daily | Cardio Fitness (VO2 max). Google's estimates from age and sex alone are left out |
| Workouts the Pixel tracked itself (Fitbit exercise tracking) | Workouts, with Google's name for them and the distance |
| ECG | A PDF in Files › Galaxios › ECG, with Google's result (such as Sinus rhythm), and its heart rate in Health |

Some things stay out:

- **ECG recordings in Health:** Apple Health takes ECGs only from Apple Watch, so they are PDFs instead.
- **Skin temperature:** Apple Health has no place an app can save it.
- **Irregular rhythm notifications:** only Apple Watch can save them to Health, and Google lists no
  Pixel Watch for them in the API.
- **Steps, heart rate, distance and floors:** the Galaxios watch app already sends them over Bluetooth.
- **Workout routes and calories:** routes would need Google's location permission too, and Google's
  workout calories include those burned at rest, which Health would count as active.

If you record the same workout in both the Galaxios watch app and the Pixel's own exercise app,
Health gets it twice. Only workouts tracked on the watch are copied, not ones logged by hand or
written to Google by other apps.

## Why you need your own Google Cloud project

Every Google Health API scope is *restricted*. An app used by the public needs Google's privacy
and security review, which Galaxios doesn't have. A project in **Testing** mode skips the review
for up to 100 test users that you add by hand, so you make one for yourself. The cost of that:
Google ends a test sign-in after **7 days**, and Galaxios asks you to sign in again.

The account must be a personal Google account (not Google Workspace), the one your Pixel Watch
uses.

## Set it up (about 10 minutes)

1. Open the [Google Cloud console](https://console.cloud.google.com/) and create a project, for
   example `galaxios-health`.
2. In **APIs & Services › Library**, find **Google Health API** and turn it on.
3. In **Google Auth Platform › Branding**, fill in an app name and your email.
4. In **Audience**: user type **External**, publishing status **Testing**. Under **Test users**,
   add the Google account your watch uses.
5. In **Data Access › Add or remove scopes**, search for "Google Health API" and add:
   - `.../auth/googlehealth.sleep.readonly`
   - `.../auth/googlehealth.health_metrics_and_measurements.readonly`
   - `.../auth/googlehealth.activity_and_fitness.readonly` (cardio fitness and workouts)
   - `.../auth/googlehealth.ecg.readonly`
6. In **Clients › Create client**, choose application type **iOS** and enter the bundle ID that
   your copy of Galaxios is signed with (`com.watchbridge.companion` unless your signing tool
   changed it). Copy the client ID: it ends in `.apps.googleusercontent.com`.
7. In Galaxios, on the Summary tab, tap **Google Health** (it shows once Galaxios has connected to
   a watch that isn't Samsung's), paste the client ID, and tap
   **Sign in with Google**. Google warns that the app isn't verified: that is your own project,
   so tap **Continue**. Leave every box ticked; whatever you untick is skipped.

The first sync goes back 30 days. After that Galaxios syncs when you open it, at most once an
hour, and you can tap **Sync now**.

## Good to know

- Google needs a while after you wake up to finish a night's sleep stages. Each sync looks back
  two days, so a late night shows up on the next one, and an edited sleep replaces the old one.
- If the Galaxios watch app also records your sleep, Health lists both; pick which one comes first
  in Health › Sleep › Data Sources & Access.
- Your tokens stay in the iPhone's keychain. Signing out removes them; to take Galaxios's access
  away entirely, remove it at <https://myaccount.google.com/permissions>.
