# Play Console checklist

Everything to fill in before the first upload, and where each answer comes from. Play Console
labels change from time to time; if a field is named differently, match it by meaning and check
the current form.

## Store listing

| Field | Value | Source |
| --- | --- | --- |
| App name (it-IT) | Tameki: spese e abbonamenti (27 characters) | `fastlane/metadata/android/it-IT/title.txt` |
| App name (en-US) | Tameki: Budget & Subscriptions (30 characters) | `fastlane/metadata/android/en-US/title.txt` |
| Short description | 73 characters in both languages | `short_description.txt` |
| Full description | under 4000 characters in both languages | `full_description.txt` |
| What's new | release notes for the version code being uploaded, under 500 characters | `changelogs/<versionCode>.txt` (1, 4 and 5 exist; the current code is 5) |
| Category | Finance |
| Contact email | a real address, monitored | not stored in this repo |
| Privacy policy URL | public page generated from `docs/privacy-policy.md` | see below |
| Default language | English (en-US), with it-IT added |

The English title "Tameki: expenses & subscriptions" is 32 characters, over the 30-character
limit, so the store title is "Tameki: Budget & Subscriptions" (exactly 30): it keeps both search keywords.

The privacy policy must be reachable at a public HTTPS URL with no login. The static site in
`site/` is generated from `docs/privacy-policy.md` (`scripts/render-privacy-site.sh`, also run by
`scripts/store-assets.sh`). Host `site/` (GitHub Pages or any static host) and paste that URL.
The contact address is already filled in.

## App content

### Data safety

Answers, with the reasoning, so the form can be filled consistently:

| Question | Answer |
| --- | --- |
| Does the app collect or share required user data types? | No |
| Data types collected | none |
| Data types shared | none |
| Is data encrypted in transit? | not applicable: no user data is transmitted |
| Can users request data deletion? | not applicable: no server-side data; uninstalling or clearing app data deletes everything |
| Is the app's data collection optional? | not applicable |
| Ads or analytics SDKs | none |

What actually crosses the network:

- `api.frankfurter.dev` receives a request for the ECB euro rates (plus a date range of one month and
  the week before it when a past movement needs older rates), and the request exposes the usual connection metadata (IP address) to that server. No identifier,
  transaction or amount is sent.
- The optional Gemini Nano download is handled by Google Play services. Receipt text is processed
  on the device and is not uploaded.
- Text recognition and the document scanner are Play services components, not files inside the APK.
  On first use Play services may download the matching model. The image and the recognised text
  stay on the device.

If Google's third-party SDK guidance changes for ML Kit, re-check this section before submitting;
the app itself adds no collection of its own.

### Notification access declaration

Under "Sensitive permissions" / "Notification listener access", the justification text. English
first, then Italian.

English:

> Tameki is a local-first expense tracker. Notification access is the core way it captures card
> payments without bank aggregation or a server: the user enables it explicitly, picks the banking
> and wallet apps to read, and Tameki turns those payment notifications into expense drafts that
> the user confirms with one tap. Every notification is parsed on the device. Text from apps that
> are not on the user's allowlist is ignored immediately and is not written to logs. Text from an
> allowlisted app stays on the phone only until the draft is confirmed or dismissed. No notification
> content is uploaded, shared or sold. Access is optional: the app is fully usable without it, and
> the user can revoke it at any time in Android settings.

Italian:

> Tameki è un'app per le spese che funziona interamente sul telefono. L'accesso alle notifiche è
> il modo principale con cui registra i pagamenti con carta senza aggregazione bancaria e senza un
> server: l'utente lo attiva esplicitamente, sceglie le app bancarie e i portafogli da leggere, e
> Tameki trasforma quelle notifiche di pagamento in bozze di spesa da confermare con un tocco.
> Ogni notifica viene analizzata sul dispositivo. Il testo delle app che non sono nell'elenco
> scelto dall'utente viene ignorato subito e non viene scritto nei log. Il testo di un'app
> nell'elenco resta sul telefono solo finché la bozza non viene confermata o scartata. Nessun
> contenuto delle notifiche viene caricato, condiviso o venduto. L'accesso è facoltativo: l'app è utilizzabile
> anche senza, e l'utente può revocarlo in qualsiasi momento dalle impostazioni di Android.

The declaration asks for a video showing the feature in use. Record: enable capture in Settings,
grant notification access, receive a payment notification from an allowlisted app, open Tameki and
confirm the draft. Keep the video under the size limit shown in the console.

### Content rating

Run the IARC questionnaire and answer from the app's actual content:

- No violence, sexuality, nudity, profanity, drugs, gambling, horror or simulated gambling.
- No user-generated content, no chat, no social features, no user-to-user interaction.
- No advertising, no in-app purchases, no loot boxes.
- The app has no in-app browser. A subscription can store a cancel URL; opening it leaves Tameki
  and opens that page in the system browser. Answer the questionnaire's questions about links and
  web access with that in mind.
- The app shows money amounts and personal finance information; that is not one of the content
  categories the questionnaire rates.

Expected outcome: suitable for all ages (PEGI 3 / Everyone), with the finance category noted.

### Target audience and other declarations

- Target age group: 18 and over. The app is a personal finance tool, not designed for children,
  and it is not submitted to the Families programme.
- App access: no login, no account, no restricted areas. Answer "all functionality is available
  without special access", then note that notification capture and the biometric lock are optional
  features with their own Android consent prompts.
- Ads: no ads.
- News app: no.
- Government app: no.
- Financial features: the app does not offer loans, credit, insurance, payment accounts or
  cryptocurrency services, so the financial products declaration does not apply. It records amounts
  the user enters, and amounts read on the device from a receipt, a payment notification, a file
  or an automation. It does not move money.
- Health: no health features.
- Data deletion: no account exists, so no deletion request flow is needed.

## Signing

Play App Signing is the default; keep the upload key safe and outside the repository.

Release builds read the upload key from the environment, as implemented in `app/build.gradle.kts`:

| Variable | Meaning |
| --- | --- |
| `TAMEKI_KEYSTORE_PATH` | absolute path to the upload keystore |
| `TAMEKI_KEYSTORE_PASSWORD` | keystore password |
| `TAMEKI_KEY_ALIAS` | key alias |
| `TAMEKI_KEY_PASSWORD` | key password |

When `TAMEKI_KEYSTORE_PATH` is not set, the release build is signed with the debug key. That build
is fine for local testing and must not be uploaded: always set the four variables for a bundle
destined for Play. `*.jks`, `*.keystore` and `*.p12` that live outside the repo stay outside it.

The copy used for uploads is `~/.config/tameki/` (`upload-keystore.p12` and `release.env`, both
mode 600). `release.env` exports the four variables, including `TAMEKI_KEYSTORE_PATH` pointing at
that keystore. `scripts/release.sh` sources that file and builds
`app/build/outputs/bundle/release/app-release.aab`. Keep an offline copy of `~/.config/tameki/`.
Play App Signing holds the app signing key, so a lost upload key can be reset through Play support.

## Graphics and screenshots

Listing graphics are generated from Compose (Roborazzi), not captured by hand, so they stay in sync
when the UI changes. Regenerate both locales and the privacy site with:

```bash
scripts/store-assets.sh
```

That runs `:app:recordStoreAssets` (gated; not part of `scripts/verify.sh` or a normal `test`),
writes into the fastlane folders below, checks pixel sizes, and strips alpha from the feature
graphic. You can also run `./gradlew :app:recordStoreAssets` alone, then re-check sizes.

The store listing is English and Italian. The app UI also ships Spanish, Croatian and Serbian;
those locales have no Play listing of their own yet.

| Asset | Requirement | fastlane path |
| --- | --- | --- |
| App icon | 512 x 512 px, 32-bit PNG | `fastlane/metadata/android/<locale>/images/icon.png` (same file both locales) |
| Feature graphic | 1024 x 500 px, PNG, no transparency | `.../images/featureGraphic.png` |
| Phone screenshots | 6 × 1080 x 2400 (9:20) PNG | `.../images/phoneScreenshots/1_today.png` … `6_today_dark.png` |
| 7-inch tablet screenshots | optional but recommended | `.../images/sevenInchScreenshots/` |
| 10-inch tablet screenshots | optional but recommended | `.../images/tenInchScreenshots/` |
| Promo video | optional, YouTube URL | console only |

Phone shots (plain screens, no captions/frames): Today, Activity, Recurring, Save, quick-add with
an amount typed, and Today in dark theme. Demo data is mid-November 2026 in EUR, Italian merchants
for it-IT and neutral ones for en-US.

## Before each upload

1. Privacy policy URL: https://antomanc.github.io/tameki/privacy.html (deployed from `site/` by `.github/workflows/pages.yml`). Regenerate `site/` with `scripts/render-privacy-site.sh` after editing `docs/privacy-policy.md`.
2. Run `scripts/release.sh`. It builds `app/build/outputs/bundle/release/app-release.aab` with the upload key. A debug-signed APK must not be uploaded.
3. Run `scripts/verify.sh` and fix anything it reports.
4. `versionCode` in `app/build.gradle.kts` is `5` and `versionName` is `0.2.0`. Bump the code before every upload, add `changelogs/<versionCode>.txt` for en-US and it-IT, and update the version named in `README.md`, `README.it.md` and `PRODUCT.md`.
5. On a clean install, walk through onboarding, notification capture, a receipt scan and a backup restore.
6. The app is in closed testing. Check whether Google's current closed-testing requirement still applies before booking a production release.
