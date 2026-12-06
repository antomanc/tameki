<div align="center">

# Tameki

貯め木 · "tree of savings"

An offline Android app for expenses and subscriptions that shows where you can save. No account, no server.<br>
A free, open-source subscription tracker and budget app with renewal reminders and no bank connection.

[![Downloads](https://img.shields.io/endpoint?url=https://antomanc.github.io/stats/badges/tameki.json)](https://antomanc.github.io/stats/)
[![CI](https://github.com/antomanc/tameki/actions/workflows/ci.yml/badge.svg)](https://github.com/antomanc/tameki/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/antomanc/tameki?include_prereleases&label=release)](https://github.com/antomanc/tameki/releases)
[![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)](#install)
[![Licence: GPL-3.0](https://img.shields.io/badge/Licence-GPL--3.0-blue)](LICENSE)

**[Download the APK](https://github.com/antomanc/tameki/releases/latest)** · [Get updates with Obtainium](#install) · [Test it on Google Play](#install)

[Install](#install) · [Features](#features) · [Privacy](#privacy) · [FAQ](#faq) · [Build](#building) · [Contribute](#contributing) · [Italiano](README.it.md)

</div>

Tameki keeps your expenses and subscriptions in one place, shows what is left to spend this month,
and points at the subscriptions and habits worth cutting. Everything runs on the phone: no account,
no server, no API keys. English, Italian, French, Spanish, German, Brazilian Portuguese, Croatian and Serbian, light and dark theme.
Free software under GPL-3.0.

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_today.png" width="200" alt="The Today screen in light theme, with the budget left for the month and recent expenses">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5_quickadd.png" width="200" alt="The quick-add sheet with a numpad and a suggested category">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_recurring.png" width="200" alt="The subscriptions list sorted by next charge">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_save.png" width="200" alt="Savings opportunities ranked by estimated yearly amount">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6_today_dark.png" width="200" alt="The Today screen in dark theme">
</p>

## Install

Tameki needs Android 12 or later.

**From GitHub:** download the APK from the [latest release](https://github.com/antomanc/tameki/releases/latest)
and open it. The current version is 0.3.0. This is a preview build. To get updates automatically you can add
`https://github.com/antomanc/tameki` to [Obtainium](https://github.com/ImranR98/Obtainium) (turn on
pre-releases while a release is marked as a pre-release).

- Play Protect may block the install in some countries, because Tameki can optionally ask for
  notification access. `adb install` of that APK works.
- The APK is signed with the developer's upload key. The Google Play build is signed differently, so
  switching between the two means uninstalling first. Export a backup from Settings before you do.

**From Google Play:** Tameki is in closed testing and not public yet. Google requires 12 testers for
14 days. If you want to help, join the [tameki-testers group](https://groups.google.com/g/tameki-testers),
then open the [testing link](https://play.google.com/apps/testing/dev.antomanc.tameki) and install.
Feedback goes in [Issues](https://github.com/antomanc/tameki/issues).

Download counts for every release are on the [stats page](https://antomanc.github.io/stats/).

## Features

**Expenses**
- Quick-add sheet with a numpad and suggested categories: amount, one category tap, save.
- Accounts, categories, notes and transfers. Multi-currency entries with a base currency; ECB
  reference rates are fetched only when needed, and a rate you enter yourself always wins.
  When you know the amount the account was actually charged, totals use that; otherwise they use
  the estimate for that day.
- A refund links to its expense. It counts in the month the money comes back, and it is not treated
  as new income. The row reads as a refund, and the expense shows what is left.
- Activity list grouped by day with totals, search and filters by period, category, account, source
  and tag. Before a captured payment is saved, Tameki looks for a movement it likely repeats and
  lets you compare them.
- Check an account against a statement date: the balance the books imply, how many movements used
  an estimate, and the 30 days ending on that date.
- Splits and tags are stored and filterable, but there is no editor for them: they arrive through CSV
  import, automation or a backup. Subcategories are not exposed in the UI yet.

**Subscriptions and bills**
- Subscriptions, bills and recurring income in one list sorted by next charge, with a 30-day renewal
  strip and a monthly or yearly total for any billing cycle.
- Reminders before a renewal and before a free trial ends.
- Price history, a flag when a price went up, and the annual plan price when you entered it.
- An "is it worth it?" rating (love, ok, rarely, unused). The review comes back after 90 days, so a
  plan you stopped using does not run on autopilot.
- A plan can be split across people; monthly and yearly totals use your share.
- Tameki can suggest a subscription from repeated monthly charges. Nothing is saved until you confirm.
- Cancel link per subscription. Opening it changes nothing; the app then asks whether you cancelled.
  You can close the plan, or keep one last charge on the calendar. Optional automatic logging of
  each charge.

**Savings**
- Ranked opportunities with an estimated yearly amount: unused or rarely used subscriptions,
  overlapping services, annual plans, price increases, trials about to convert, category spikes
  against your own average, small frequent purchases projected over a year.
- Budgets with a pace bar, savings goals, and six-month spending bars. A run of days without spending
  is noted as encouragement, with no amount attached. Estimates are labelled as
  estimates, and a saving only appears when the data supports it. An opportunity can show the
  arithmetic behind its yearly figure.

**Receipts**
- Attach a receipt to a transaction and read it on the device: Gemini Nano where the phone supports
  it, otherwise ML Kit text recognition, then a heuristic parser. Amount, date, merchant and line items
  come as a draft you correct before saving. Scanning uses the Play services document scanner and
  does not ask for the camera permission; if that scanner is missing, you pick a photo instead.

**AI without API keys**
- The app speaks a documented JSON format ([docs/ai-format.md](docs/ai-format.md)). Copy a ready
  prompt, paste your chatbot's answer back, preview what will be imported. Sharing text or an image
  to Tameki works too. Nothing is sent to an AI service by the app. Prompts are Italian when the
  app language is Italian, and English for every other language.

**Automation and quick entry**
- `tameki://add?...` deep links and an intent action for Tasker, shortcuts and assistants. By default
  they open a prefilled sheet; silent saves stay off until you allow them
  ([docs/automation.md](docs/automation.md)).
- Two home screen widgets (quick add and month summary), a Quick Settings tile and app shortcuts.
- Optional payment notification capture: read notifications from the banking and wallet apps you
  choose and turn them into drafts you confirm. Parsed on the phone; text from other apps is ignored.

## Privacy

No account, no analytics, no ads. The database stays in the app's private storage.

- The network is used for ECB reference rates (when you use a currency other than your base one)
  and for Play services model downloads: Gemini Nano, text recognition and the document scanner.
  Those requests do not include your transactions. Everything else works offline.
- Encrypted backup and restore with a password you choose, manual or scheduled to a folder you pick.
  CSV import with column mapping, CSV and JSON export. Android's own backup of this app is off.
- Optional lock with a fingerprint, or with the device PIN or pattern. You can hide balances when
  Tameki opens; the recents screenshot is hidden with them.

Full policy: [Tameki privacy policy](https://antomanc.github.io/tameki/privacy.html), also linked
inside the app (Settings → About).

## FAQ

<!-- scripts/render-privacy-site.sh copies these questions to the landing page (site/index.html). -->

**Is there a free Android subscription tracker that works offline, without an account?**
Tameki. It keeps subscriptions, bills and expenses on the phone, with no sign-up, no server and no
bank connection. It is free software (GPL-3.0) and needs Android 12 or later. There is no iPhone
version.

**How do I find out which subscriptions to cancel?**
Rate each plan (worth it, fine, rarely used, unused); the question comes back after 90 days.
The Save tab ranks opportunities by estimated yearly amount: unused or rarely used plans, overlapping services,
cheaper annual plans, price increases, trials about to convert and spending spikes. Each one can
show the arithmetic behind its figure.

**Can I track spending without linking my bank account?**
Yes. Add expenses with the quick-add sheet, a widget, the Quick Settings tile or a deep link; import
a bank CSV with column mapping; scan a receipt; or let Tameki read payment notifications from the
banking apps you choose. All of it is parsed on the phone and saved only after you confirm.

**Can ChatGPT, Gemini or Claude add expenses to it?**
Yes, without an API key. Tameki gives you a ready prompt; paste the chatbot's JSON answer back and
preview it before importing ([format](docs/ai-format.md)). The app itself sends nothing to an AI
service.

**Does it remind me before a free trial ends or a subscription renews?**
Yes, with a reminder before each renewal and before a trial converts.

**Can I move my data in and out?**
CSV import, CSV and JSON export, and encrypted backups to a folder you pick, by hand or on a
schedule.

**Is it on Google Play?**
Not publicly yet: it is in closed testing. Install the APK from GitHub Releases, or follow it with
Obtainium.

**Is there an iPhone version?**
No. Tameki is Android only (Android 12 or later).

## Building

You need JDK 21 and an Android SDK. The app compiles against platform 37, targets 36, and requires
Android 12 (API 31).

```bash
export ANDROID_HOME="$HOME/Android/Sdk"   # or set sdk.dir in local.properties
scripts/verify.sh
```

`scripts/verify.sh` runs the convention checks, unit tests, lint and the debug and release builds;
CI runs the same script. For a quicker loop use `./gradlew :core:model:test` or
`./gradlew :app:assembleDebug`.

Release signing reads `TAMEKI_KEYSTORE_PATH`, `TAMEKI_KEYSTORE_PASSWORD`, `TAMEKI_KEY_ALIAS` and
`TAMEKI_KEY_PASSWORD`. Without them the release build falls back to the debug key and must not be
distributed. Keystores and local configuration are excluded from Git.

## Architecture

| Module | Kind | Depends on |
| --- | --- | --- |
| `core:model` | pure JVM | nothing: entities, money, parsers, insights |
| `core:data` | Android library | `core:model`: Room, backup, CSV, exchange rates, settings |
| `core:ui` | Android, Compose | `core:model`: theme and shared components |
| `scan:api` | pure JVM | `core:model`: receipt reader contract |
| `scan:mlkit` | Android library | `scan:api`, `core:model`: OCR and Gemini Nano |
| `capture` | Android library | `core:model`, `core:data`: payment notification listener |
| `feature:*` | Android, Compose | `core:model`, `core:data`, `core:ui`, `scan:api` |
| `widget` | Android, Glance | `core:model`, `core:data`, `core:ui` |
| `app` | application | everything: DI, navigation, deep links, tile |

Decisions that need a test live in `core:model` as pure functions. Time comes from an injected
`java.time.Clock`, every external capability sits behind an interface, and features never depend on
each other. Roborazzi tests record a PNG per screen (light, dark, and 200% font where that screen
has one) under `build/outputs/roborazzi` on each unit-test run. CI uploads those files and does not
fail when a picture changes. A few semantics tests do fail the build if a chip or an amount loses
the label TalkBack should speak.

## Contributing

[Report a bug or suggest a feature](https://github.com/antomanc/tameki/issues). For bugs, include your
Android version, device, app version and the steps to reproduce, and remove amounts and other
personal data from logs and screenshots.

For a substantial change, open an issue first to discuss scope. Keep pull requests focused and run
`scripts/verify.sh` before calling work done. UI changes need a look at the new Roborazzi PNGs
(they are build output, not files to commit) and a check on a running device or emulator.
Translations live in each module's `res/values/strings.xml` (English) and in
`values-it`, `values-es`, `values-fr`, `values-de`, `values-pt-rBR`, `values-hr` and `values-sr`. A new string needs all eight.

More: [PRODUCT.md](PRODUCT.md) and [DESIGN.md](DESIGN.md) (scope and design rules),
[AGENTS.md](AGENTS.md) (module boundaries and conventions), [docs/README.md](docs/README.md),
[llms.txt](llms.txt) (a short summary for language models).

## Sibling apps

Tameki has two sibling apps by the same author. They are also local-first, need no account and are licensed under GPL-3.0.

- [Ameki](https://github.com/antomanc/ameki): weather on the home screen, with widgets, hourly charts and a ten-day forecast.
- [Kateki](https://github.com/antomanc/kateki): a calorie and macro tracker. Type, say or photograph a meal, and the numbers come from food tables.

## Credits

- Typeface: [Hanken Grotesk](https://github.com/marcologous/hanken-grotesk) (OFL), bundled.
- [Ameki](https://github.com/antomanc/ameki), the weather app, is the design sibling.

## Licence

GNU General Public License, version 3. See [LICENSE](LICENSE).
[LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md) adds the permission needed to link Tameki with Google
Play services, Google ML Kit and the Jetpack libraries.
