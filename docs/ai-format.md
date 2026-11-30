# Tameki AI exchange format (v1)

Contract between the app and any external chatbot, agent or automation.
The app never calls an LLM API; the user copies a prompt, pastes JSON back (or opens a `tameki://add` link).

Machine-readable schema: [`ai-format.schema.json`](ai-format.schema.json).

Settings → JSON export writes the journal in this format (with `time`, `id`, `to_account` for transfers and `refund_of` for refunds linked to an expense), so an export comes back in through the AI import.

## Envelope

```json
{
  "tameki": 1,
  "transactions": [ /* optional */ ],
  "subscriptions": [ /* optional */ ]
}
```

- `tameki` (required): format version. Only `1` is accepted.
- Unknown fields are ignored.
- The parser is lenient: it strips Markdown code fences and surrounding prose, finds the first JSON object, accepts amounts as numbers or strings (including comma decimals), defaults missing `currency` to the user's base currency, and missing `date` to today. It never throws; problems are returned per path.

## Transaction object

| Field | Type | Notes |
| --- | --- | --- |
| `date` | string | ISO-8601 date `YYYY-MM-DD`. Default: today. |
| `time` | string | `HH:MM` or `HH:MM:SS`. Default: noon. |
| `kind` | string | `expense` (default), `income`, `transfer`. |
| `amount` | string or number | Always positive. `"12.50"`, `12.50`, `"12,50"` all work. |
| `currency` | string | ISO 4217. Default: base currency. |
| `charged_amount` | string or number | Optional positive amount actually posted to the account. Include only when known. Requires `charged_currency`. |
| `charged_currency` | string | ISO 4217, the currency of the selected account. It must differ from `currency`. Requires `charged_amount`. |
| `merchant` | string | Optional. |
| `category` | string | Hint matched to a local category name/synonym. |
| `account` | string | Hint matched to an account name. For a transfer, the account the money leaves. |
| `to_account` | string | Transfer only: the account that receives the money. Must be a different account in the same currency as `account` and `amount`, or the row is skipped with a problem. |
| `note` | string | Optional. |
| `tags` | string[] | Optional. |
| `items` | array | Line items `{ "name", "amount", "quantity"? }`. |
| `id` | string or number | Optional. Local to this file: lets a refund point at its expense. |
| `refund_of` | string or number | Income only: the `id` of the expense in the same file this money gives back. Same currency as that expense, and the refunds of one expense never add up to more than it. A link that breaks these rules is dropped with a problem; the row still imports as income. |

For a USD 10 purchase actually charged EUR 9.30, use
`"amount": "10.00", "currency": "USD", "charged_amount": "9.30", "charged_currency": "EUR"`.
Transfers omit both charge fields. The import reports an invalid pair and keeps the original movement. CSV exports use the same optional column names.

## Subscription object

| Field | Type | Notes |
| --- | --- | --- |
| `name` | string | Required. |
| `amount` | string or number | Positive period price. |
| `currency` | string | ISO 4217. Default: base. |
| `cycle` | string | `"1 month"`, `"3 month"`, `"1 year"`, `"2 week"`, … |
| `next_date` | string \| null | Next charge date. |
| `trial_ends_on` | string \| null | Trial end date. |
| `category` | string | Hint. |
| `cancel_url` | string \| null | Optional. |

## Example (canonical)

This example is asserted by unit tests — keep it in sync with the schema.

```json
{
  "tameki": 1,
  "transactions": [
    {
      "date": "2026-11-18",
      "time": "13:05",
      "kind": "expense",
      "amount": "12.50",
      "currency": "EUR",
      "merchant": "Esselunga",
      "category": "Groceries",
      "account": "Card",
      "note": "",
      "tags": [],
      "items": [
        { "name": "Latte", "amount": "1.29", "quantity": 1 }
      ]
    }
  ],
  "subscriptions": [
    {
      "name": "Netflix",
      "amount": "13.99",
      "currency": "EUR",
      "cycle": "1 month",
      "next_date": "2026-12-01",
      "trial_ends_on": null,
      "category": "Entertainment",
      "cancel_url": null
    }
  ]
}
```

## Deep link: `tameki://add`

Automation entry for Tasker, shortcuts and assistants. Opens a prefilled add sheet unless the user enabled silent saves and `save=1`.

```
tameki://add?amount=12.50&currency=EUR&kind=expense&merchant=Esselunga&category=Groceries&account=Card&date=2026-11-18&note=Latte&tags=food,shop&save=0
```

| Query | Meaning |
| --- | --- |
| `amount` | Decimal amount (locale-tolerant). |
| `currency` | ISO 4217. Default: base. |
| `kind` | `expense` \| `income` \| `transfer`. |
| `merchant` | Free text. |
| `category` | Category hint. |
| `account` | Account hint. For a transfer, the source account. |
| `to_account` | Transfer only: destination account name. |
| `date` | `YYYY-MM-DD`. |
| `note` | Free text. |
| `tags` | Comma-separated. |
| `save` | `0`/`false` = open sheet (default); `1`/`true` = silent save if allowed. |

Malformed URIs are rejected with a reason string; the app must not invent amounts.
A transfer is saved only between two different accounts in the same currency as the amount; otherwise the sheet opens with the problem shown, even when `save=1`.
