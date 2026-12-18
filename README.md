# VandiLedger

A tiny Android app to track expenses, mileage and service reminders for your bikes and cars. *Vandi* is Tamil for vehicle.

The whole app is about 250 KB. It works offline, has no ads or accounts, and does not ask for internet permission, so your data stays on your phone.

<p>
  <img src="docs/home.png" width="19%" alt="Dashboard for a bike with odometer, due service and mileage">
  <img src="docs/add.png" width="19%" alt="Adding a fuel entry">
  <img src="docs/entries.png" width="19%" alt="Searchable list of entries">
  <img src="docs/spends.png" width="19%" alt="Yearly spending as a pie chart">
  <img src="docs/home_dark.png" width="19%" alt="Dashboard in dark mode">
</p>

## What it does

- **Dashboards:** one for each bike and car, under the name you give it, with odometer, mileage, cost per km and what is due.
- **Entries:** fuel, service, repair, puncture, PUC, insurance, FASTag, parking, fines and more, for today or any past date. Search by note, category or vehicle.
- **Fuel:** type any two of amount, litres and price per litre, and the third fills itself in.
- **Mileage:** worked out from full tank to full tank. Partial fills are counted, and a forgotten fill-up can be marked.
- **Reminders:** every so many months or years, every so many km, or both, whichever comes first.
- **Spends:** by month or by year, with a pie chart by category, a month-by-month chart and totals per vehicle.
- **Backup:** save and restore one file, automatic backup to a folder you pick, and CSV export.

## Install

1. On your phone, download the `.apk` file from the [latest release](https://github.com/Pishone/VandiLedger/releases/latest).
2. Open it. If Android asks, allow your browser or file manager to install apps.

It needs Android 8 or newer. To update, install the newer APK over the old one. Your data is kept.

## Good to know

- **Reminder timing:** you get a notification 15 days or 300 km before something is due, another when it is due, and then one a week until you tap Done.
- **Distance reminders:** the app only knows the odometer readings you enter. Between readings it estimates from your usual daily distance.
- **Missing notifications:** some phones stop background apps to save battery. If reminders do not arrive, set the app's battery use to Unrestricted in the phone's settings.
- **Backups:** automatic backups stay on the phone, so copy one somewhere else now and then.

## Build

You need JDK 21 and the Android SDK (platform 36).

```sh
./gradlew testDebugUnitTest lintDebug   # tests and checks
./gradlew installDebug                  # install a test copy on a connected phone
```

The test copy has its own data and sits next to the real app.

### Make a release

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, commit and push.
2. Push a matching tag, for example `git tag -m "v1.0.1" v1.0.1 && git push origin v1.0.1`.

GitHub Actions then builds the signed APK and publishes it as a release. It needs two repository secrets: `KEYSTORE_BASE64` (the signing key file in base64) and `KEYSTORE_PASSWORD`.

## License

[MIT](LICENSE). The app includes the [Anek Tamil](https://github.com/EkType/Anek) typeface (SIL Open Font License) and [Material Symbols](https://github.com/google/material-design-icons) icons (Apache License 2.0). Their licenses are in [`licenses`](licenses).
