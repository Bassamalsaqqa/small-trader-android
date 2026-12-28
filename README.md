# التاجر الصغير · Small Trader for Android

An Arabic-first Kotlin and Compose client for [Account](https://github.com/Bassamalsaqqa/account). Laravel posts every business event. The device keeps work that still needs confirmation.

## Current Release & Verification Reality

Deploy and verify Account **b1.6** before distributing **1.4.15 (21)**. Product creation requires public unit IDs and replay protection.

The previous verified pair, **1.4.14 (20)** (`14f5e2ff`) and b1.5 (`9fcea743`), supported online sales and recovery. Offline sales and subscription enforcement were off. Recheck server flags.

Before upgrading in place, match `git rev-parse HEAD`, [version and code](app/build.gradle.kts), API pair, APK hash and signer to the owner’s private receipt.

**Check sale status** is read-only. If the server confirms no record, verify the amount before choosing **Retry original sale**. Never collect cash twice. Ask a manager to resolve persistent authentication locks. Never clear app data.

[Physical acceptance](https://github.com/Bassamalsaqqa/small-trader-android/issues/26) requires separate real-device testing. Camera scanning, Bluetooth printing, mobile discounts and shift closure remain unavailable.

| To do this | Start here |
|---|---|
| Build, sign in or test | [Local setup](docs/LOCAL_ANDROID_HANDOFF.md) and [paired HTTP tests](tools/paired/README.md) |
| Trace a merchant task or a missing action | [Screens and permissions](docs/SURFACE_COVERAGE.md) and [product search](docs/workflows/product-picker.md) |
| Change the API or local storage | [Engineering rules](AGENTS.md), [frozen contract](docs/integration/mobile-v1/ADR-0001-mobile-v1-contract.md), [revision 3](docs/integration/mobile-v1-revision-3-decisions.md) and [offline recovery](docs/OFFLINE_PERSISTENCE_CORRECTION_HANDOFF.md) |
| Sign, upgrade or verify earlier builds | [Release procedure and signed history](docs/RELEASING.md) |
| Review design assets | [Font licenses](docs/fontlicense/README.md) and [brand provenance](docs/PARENT_BRAND_PROVENANCE.md) |

## Historical build reports

The first manifest covers design briefs, checkout and shell reviews, acceptance reports and historical integration notes. The second covers earlier build and test outputs. Use a checkout with the original history. Each extraction uses a new directory. The [release record](https://github.com/Bassamalsaqqa/account/issues/112#issuecomment-7373955277) tracks later work.

```bash
restore_trader_records() {
    local root dest
    root=$(git rev-parse --show-toplevel) || return
    dest=$(mktemp -d) || return
    cut -c67- "$root/docs/$2.sha256" | xargs -d '\n' git -C "$root" archive "$1" -- | tar -x -C "$dest" || return
    (cd "$dest" && sha256sum -c "$root/docs/$2.sha256") && printf '%s\n' "$dest"
}
restore_trader_records 14f5e2ffe12d73b40fe2b525ff2a71f95542a27f historical-design
restore_trader_records 711be4a5d09681ae69a9ac5f327055e5968d760d historical-reports
```
