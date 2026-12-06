# Tameki

Open source (GPL-3.0) Android app that tracks expenses and subscriptions and, above all, shows where you can save. Local-first: no account, no server, no API keys. Closed testing on Google Play. English, Italian, Spanish, Croatian and Serbian. The current version is 0.2.0.

## Principles
- **Entering an expense takes under 3 seconds.** Numpad sheet, suggested category, widget, Quick Settings tile, share sheet, payment notifications.
- **Every screen answers "where is my money going and what can I cut?"** Savings are a yearly amount in the base currency, not abstract charts.
- **Never invent numbers.** An insight shows a saving only when the data supports it (e.g. "switch to annual" only when the user entered the annual price). A run of days without spending is encouragement, with no amount.
- **AI-friendly without keys.** The app speaks a documented JSON format; users bring their own chatbot (ChatGPT, Claude, Gemini) through copy-prompt / paste-result and the share sheet. Prompts are Italian when the app language is Italian, and English otherwise. On-device reading tries Gemini Nano first, then ML Kit text recognition, then a heuristic parser.
- **The user's data is theirs.** Encrypted backup, CSV import/export, nothing leaves the phone unless the user exports it. Android backup of this app is off.

## Features (current)
1. **Quick add**: numpad bottom sheet, accounts, categories, notes, multi-currency with a base currency. A known actual charge is what totals use; otherwise the day's estimate. A refund links to its expense and counts in the month the money comes back. Splits and tags are preserved, read and filtered (and can arrive through import or automation), but there is no split or tag editor; subcategories stay schema-only.
2. **Receipts**: photo attached to a transaction. Gemini Nano where available, then ML Kit OCR, then a heuristic parser, fills amount, date, merchant and line items for review. The scanner is Play services' document scanner: no camera permission. If it is missing, the user picks a photo.
3. **Recurring payments**: subscriptions, bills and recurring income. Reminders before renewal and before a free trial ends, price history with price-increase alerts, normalized monthly/yearly cost, a share when the plan is split across people, cancel link. Opening the link changes nothing; the user then confirms the cancellation, or keeps one last charge. "Is it worth it?" rating, asked again after 90 days. Optional automatic logging of each charge. A suggestion can be offered from repeated monthly charges; it is saved only when the user confirms.
4. **Budgets and goals**: per-category or total budgets (weekly/monthly) with pace projection, savings goals.
5. **Savings ("Risparmia") screen**: ranked opportunities with an estimated yearly saving: unused or low-value subscriptions, overlapping subscriptions, annual-plan savings, price increases, trials ending, category spikes vs your average, small frequent purchases projected over a year, budgets at risk. The no-spend streak carries no amount. An opportunity can show how its figure was calculated.
6. **Payment notification capture** (opt-in): reads notifications from allowlisted banking/wallet apps on device, proposes transactions in an Inbox to confirm with one tap. A likely duplicate is compared with the existing movement before it is booked.
7. **AI bridge**: copy a ready prompt (receipt extraction, natural-language bulk entry, month analysis), paste the chatbot's JSON back, preview and import. Share an image or text to the app.
8. **Automation API**: `tameki://add?...` deep link and an explicit intent action for Tasker, shortcuts and assistants. Opens a prefilled sheet unless the user allows silent saves. Details in `docs/automation.md`.
9. **Widgets** (quick add, month summary), Quick Settings tile, app shortcuts. There is no next-renewals widget.
10. **Data**: encrypted backup/restore (manual and scheduled to a chosen folder), CSV import with column mapping (to migrate from other apps) and CSV/JSON export. App lock with a strong biometric or the device PIN or pattern. Hide balances when the app opens, including the recents screenshot. Check an account balance against a statement date. Today sums the accounts in the base currency; any account can be left out of that total.

## Out of scope (v1)
Bank aggregation, cloud sync, multi-device, in-app LLM API keys, desktop MCP companion.
