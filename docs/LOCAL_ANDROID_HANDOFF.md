# Build and run Small Trader

Open the repository root in Android Studio. Use JDK 21, Android SDK 36.1, the checked-in Gradle wrapper and a local SDK path. Keep credentials, local properties, build products and device records out of Git. [The app build](../app/build.gradle.kts) owns SDK levels, package identity and flags. [The version catalogue](../gradle/libs.versions.toml) owns dependencies.

Use Python 3.10 or newer and the [pinned validator packages](../tools/requirements-validator.txt). The debug build expects an ignored `debug.keystore` at the repository root. Reuse the matching development key for an in-place debug upgrade. On a fresh workstation, generate a disposable debug key only if none exists. Keep it separate from release signing.

```bash
python3 -m venv .venv
. .venv/bin/activate
python3 -m pip install -r tools/requirements-validator.txt
if [ ! -e debug.keystore ]; then
    keytool -genkeypair -keystore debug.keystore -alias androiddebugkey \
      -storepass android -keypass android -keyalg RSA -keysize 2048 \
      -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
fi
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
python3 tools/validate-mobile-contract.py
python3 -O tools/validate-mobile-contract.py
```

Run the [paired HTTP harness](../tools/paired/README.md) separately with exact Account and Android commits. For the optional 1,000-record outbox test, use a disposable workspace.

```bash
OUTBOX_BENCHMARK_ENABLED=true ./gradlew :app:testDebugUnitTest \
  --tests "com.example.data.mobile.outbox.OutboxScaleBenchmarkHarnessTest"
```

## Choose the workspace

[MainActivity](../app/src/main/java/com/example/MainActivity.kt) requests the merchant shell. With a valid HTTPS origin it opens the authenticated flow even when `smalltrader.staffReadWorkspace=false`. The default points at the live service. Use a disposable backend for tests. For a debug emulator, pass both options below and set the port to your isolated server's reverse mapping.

```bash
./gradlew :app:assembleDebug \
  -Psmalltrader.staffWorkspaceOrigin=http://127.0.0.1:8080 \
  -Psmalltrader.staffAllowHttpLoopback=true
```

A blank or invalid origin shows setup. Demo requires an explicit debug entry. The separate staff read workspace, loopback, offline owner pilot and insecure release signing default off. A pilot also requires approved catalogue limits, an active server lease, the same boot and valid elapsed time. Keep these controls off for distribution.

## Protect work during troubleshooting

- A session belongs to one company, actor and device. Keystore protects session data under `noBackupFilesDir`. Authentication denial can lock pending work. Reauthenticate in the original scope.
- Room v3 migrates v1 → v2 → v3 in place. Keep encrypted event bytes, stable references, receipts and locks. Never clear storage to resolve a failed migration, signature mismatch or missing key. Follow the [upgrade procedure](RELEASING.md).
- V1 serves sign-in, bootstrap, catalogue, documents and settlements. V2 owns online sale delivery and the gated offline path. Inspect [surface coverage](SURFACE_COVERAGE.md) before inferring support from a route or a demo.
