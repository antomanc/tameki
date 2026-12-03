# Docs

| Document | Who it is for |
| --- | --- |
| [README.md](../README.md), [README.it.md](../README.it.md) | Install, what the app does, how to build it |
| [PRODUCT.md](../PRODUCT.md) | Scope: what is in, what is out |
| [DESIGN.md](../DESIGN.md) | Visual and interaction rules |
| [privacy-policy.md](privacy-policy.md) | The policy. `scripts/render-privacy-site.sh` writes `site/privacy.html` from it, and `site/index.html` from the README FAQ |
| [play-console.md](play-console.md) | Store listing, declarations, the release bundle |
| [ai-format.md](ai-format.md) | JSON exchanged with a chatbot. The schema is [ai-format.schema.json](ai-format.schema.json) |
| [automation.md](automation.md) | Deep links, the explicit intent, shortcuts, widgets |
| [spec/domain.md](spec/domain.md) | Domain contracts in `core:model` |
| [adr/](adr/) | Architecture decisions. Numbers in use: 0001, 0003, 0004. 0002 was never written |
| [tester-posts.md](tester-posts.md) | Drafts for the closed-test call. Post them only when the track and the group are live |

Store screenshots live under `fastlane/metadata/android/`, not in `docs/screenshots/`.
