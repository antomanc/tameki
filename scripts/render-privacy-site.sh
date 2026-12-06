#!/usr/bin/env bash
# Build site/privacy.html from docs/privacy-policy.md and site/index.html from the README FAQ.
set -euo pipefail
cd "$(dirname "$0")/.."

uv run --with markdown python3 - <<'PY'
from pathlib import Path
import html
import markdown
import re

md_path = Path("docs/privacy-policy.md")
site = Path("site")
site.mkdir(parents=True, exist_ok=True)
raw = md_path.read_text(encoding="utf-8")

updated = re.search(r"^Last updated:\s*(.+)$", raw, re.M)
header_updated = updated.group(1).strip() if updated else "unknown"

# Drop the leading H1; the page title carries the brand. The date is the header line.
body_md = re.sub(r"^#\s+.*\n+", "", raw, count=1)
body_md = re.sub(r"^Last updated:.*\n+", "", body_md, count=1, flags=re.M)
# Promote locale H2 sections and keep the rest.
body_html = markdown.markdown(
    body_md,
    extensions=["sane_lists", "smarty"],
    output_format="html5",
)

css = """
:root {
  color-scheme: light dark;
  --paper: #F2F0EA;
  --ink: #1C1D1A;
  --muted: #5C5D58;
  --leaf: #2E7D4F;
  --rule: rgba(28, 29, 26, 0.12);
  --link: #1F6F5C;
}
@media (prefers-color-scheme: dark) {
  :root {
    --paper: #141513;
    --ink: #ECEAE3;
    --muted: #A8A79F;
    --leaf: #6FCF97;
    --rule: rgba(236, 234, 227, 0.14);
    --link: #6FCF97;
  }
}
* { box-sizing: border-box; }
html { font-size: 106%; }
body {
  margin: 0;
  min-height: 100vh;
  background:
    radial-gradient(1200px 600px at 10% -10%, rgba(31, 111, 92, 0.08), transparent 60%),
    var(--paper);
  color: var(--ink);
  font-family: "Iowan Old Style", "Palatino Linotype", Palatino, "Book Antiqua", Georgia, serif;
  line-height: 1.55;
}
header, main, footer {
  width: min(42rem, calc(100% - 2.5rem));
  margin-inline: auto;
}
header {
  padding: 2.75rem 0 1.25rem;
}
header a.brand {
  font-family: "Avenir Next", "Segoe UI", system-ui, sans-serif;
  font-weight: 300;
  font-size: 1.75rem;
  letter-spacing: -0.02em;
  color: var(--ink);
  text-decoration: none;
}
header p {
  margin: 0.6rem 0 0;
  color: var(--muted);
  font-size: 0.98rem;
}
main {
  padding-bottom: 3.5rem;
}
h2 {
  font-family: "Avenir Next", "Segoe UI", system-ui, sans-serif;
  font-weight: 500;
  font-size: 1.35rem;
  margin: 2.4rem 0 0.85rem;
  letter-spacing: -0.01em;
}
h3 {
  font-family: "Avenir Next", "Segoe UI", system-ui, sans-serif;
  font-weight: 500;
  font-size: 1.05rem;
  margin: 1.6rem 0 0.55rem;
}
p, li { color: var(--ink); }
p { margin: 0.65rem 0; }
ul { padding-left: 1.2rem; margin: 0.5rem 0 0.9rem; }
li { margin: 0.28rem 0; }
a { color: var(--link); }
hr {
  border: 0;
  border-top: 1px solid var(--rule);
  margin: 2.2rem 0;
}
footer {
  padding: 0 0 2.5rem;
  color: var(--muted);
  font-size: 0.9rem;
}
.skip {
  position: absolute;
  left: -999px;
}
.skip:focus {
  left: 1rem;
  top: 1rem;
  background: var(--paper);
  padding: 0.4rem 0.7rem;
  z-index: 2;
}
"""

privacy = f"""<!DOCTYPE html>
<html lang="it">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="color-scheme" content="light dark">
  <title>Tameki — Privacy policy</title>
  <meta name="description" content="Tameki privacy policy. Local-first expense tracking; no account, no server.">
  <style>{css}</style>
</head>
<body>
  <a class="skip" href="#content">Skip to content</a>
  <header>
    <a class="brand" href="index.html">Tameki</a>
    <p>Privacy policy · Last updated {header_updated}</p>
  </header>
  <main id="content">
{body_html}
  </main>
  <footer>
    <p><a href="index.html">Home</a> · Contact: <a href="mailto:an.manc25@gmail.com">an.manc25@gmail.com</a></p>
  </footer>
</body>
</html>
"""

# Landing page: intro, screenshots and the README FAQ, with schema.org JSON-LD built from
# the same questions so search engines and AI assistants see what visitors see.
import json

readme = Path("README.md").read_text(encoding="utf-8")
faq_md = re.search(r"## FAQ\n(.*?)\n## ", readme, re.S).group(1)
qas = re.findall(r"\*\*(.+?)\*\*\n(.*?)(?=\n\n|\Z)", faq_md, re.S)
REPO_BLOB = "https://github.com/antomanc/tameki/blob/main/"
SHOTS = "https://raw.githubusercontent.com/antomanc/tameki/main/fastlane/metadata/android/en-US/images/phoneScreenshots/"

def faq_answer_html(text):
    text = html.escape(" ".join(text.split()), quote=False)
    return re.sub(
        r"\[(.+?)\]\((.+?)\)",
        lambda m: f'<a href="{m.group(2) if m.group(2).startswith("http") else REPO_BLOB + m.group(2)}">{m.group(1)}</a>',
        text,
    )

faq_html = "\n".join(f"<h3>{html.escape(q)}</h3>\n<p>{faq_answer_html(a)}</p>" for q, a in qas)
json_ld = [
    {
        "@context": "https://schema.org",
        "@type": "MobileApplication",
        "name": "Tameki",
        "operatingSystem": "Android 12+",
        "applicationCategory": "FinanceApplication",
        "offers": {"@type": "Offer", "price": "0", "priceCurrency": "EUR"},
        "license": "https://www.gnu.org/licenses/gpl-3.0.html",
        "url": "https://antomanc.github.io/tameki/",
        "downloadUrl": "https://github.com/antomanc/tameki/releases/latest",
        "codeRepository": "https://github.com/antomanc/tameki",
        "author": {"@type": "Person", "name": "Antonio Mancini"},
        "inLanguage": ["en", "it", "fr", "es", "de", "pt-BR", "hr", "sr"],
        "description": "Free, open-source, offline Android app for expenses and subscriptions that shows where you can save. No account, no server, no bank connection. Subscription tracker with renewal and free-trial reminders, savings suggestions, CSV import, receipt scanning on device, and AI chatbot import without API keys.",
    },
    {
        "@context": "https://schema.org",
        "@type": "FAQPage",
        "mainEntity": [
            {
                "@type": "Question",
                "name": q,
                "acceptedAnswer": {"@type": "Answer", "text": re.sub(r"\[(.+?)\]\(.+?\)", r"\1", " ".join(a.split()))},
            }
            for q, a in qas
        ],
    },
]
shots = [
    ("1_today", "The Today screen with the budget left for the month"),
    ("3_recurring", "Subscriptions sorted by next charge"),
    ("4_save", "Savings opportunities ranked by yearly amount"),
]
shots_html = "\n".join(
    f'<img src="{SHOTS}{name}.png" alt="{alt}" width="180" loading="lazy">' for name, alt in shots
)
landing_css = css + """
.shots { display: flex; gap: 0.8rem; overflow-x: auto; padding: 0.5rem 0 1rem; }
.shots img { width: 180px; height: auto; border-radius: 14px; border: 1px solid var(--rule); flex: none; }
.cta { display: inline-block; margin: 0.4rem 0.8rem 0.4rem 0; padding: 0.6rem 1rem; border-radius: 999px; background: var(--leaf); color: var(--paper); text-decoration: none; font-family: "Avenir Next", "Segoe UI", system-ui, sans-serif; font-weight: 500; }
.cta.ghost { background: transparent; color: var(--link); border: 1px solid var(--rule); }
"""

index = f"""<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="color-scheme" content="light dark">
  <title>Tameki: offline subscription and expense tracker for Android, no account</title>
  <meta name="description" content="Free, open-source Android app for expenses and subscriptions that shows where you can save. Works offline, no account, no bank connection. Renewal and free-trial reminders, savings suggestions, CSV import, receipt scanning.">
  <link rel="canonical" href="https://antomanc.github.io/tameki/">
  <meta property="og:title" content="Tameki: expenses, subscriptions and where to save">
  <meta property="og:description" content="Offline Android app, no account, no server. Free software (GPL-3.0).">
  <meta property="og:type" content="website">
  <meta property="og:url" content="https://antomanc.github.io/tameki/">
  <meta property="og:image" content="{SHOTS}1_today.png">
  <script type="application/ld+json">
{json.dumps(json_ld, ensure_ascii=False, indent=1)}
  </script>
  <style>{landing_css}</style>
</head>
<body>
  <a class="skip" href="#content">Skip to content</a>
  <header>
    <a class="brand" href="index.html">Tameki</a>
    <p>貯め木 · Expenses, subscriptions and where to save. All on your phone, no account.</p>
  </header>
  <main id="content">
<p>Tameki is a free, offline Android app that keeps your expenses and subscriptions in one place, shows what is left to spend this month, and points at the subscriptions and habits worth cutting. No account, no server, no bank connection. English, Italian, French, Spanish, German, Brazilian Portuguese, Croatian and Serbian. Android 12 or later.</p>
<p><a class="cta" href="https://github.com/antomanc/tameki/releases/latest">Download the APK</a><a class="cta ghost" href="https://github.com/antomanc/tameki">Source on GitHub</a></p>
<div class="shots">
{shots_html}
</div>
<h2>Questions</h2>
{faq_html}
  </main>
  <footer>
    <p><a href="privacy.html">Privacy policy</a> · <a href="{REPO_BLOB}README.it.md">Italiano</a> · GPL-3.0 © 2026 Antonio Mancini</p>
  </footer>
</body>
</html>
"""

(site / "privacy.html").write_text(privacy, encoding="utf-8")
(site / "index.html").write_text(index, encoding="utf-8")
print(f"Wrote {site / 'index.html'} and {site / 'privacy.html'}")
PY
