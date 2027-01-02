# Android host qualification, 2 January

## Reproduce the isolated build

The Android inputs are [#44 at 12959c35](https://github.com/Bassamalsaqqa/small-trader-android/commit/12959c35e46512193a781d67c289a409609b9638) and [#43 at 180b5fa8](https://github.com/Bassamalsaqqa/small-trader-android/commit/180b5fa8b548f8045024fd870b67267fe83d7c69). The latter supplies the standard checkout advisory credit change. No branch integration is needed. The Git tree for the combination is `807c35fb7596392035cb758d94f015f5f1c9b15c`.

Use a prepared Linux host with both commits, CPUs 0 and 1, JDK 21, Android SDK and cached Gradle and Robolectric dependencies. From the repository root, choose a fresh private directory. The script extracts tracked sources, checks the two supplemental compilation inputs and writes synthetic JPEGs under the selected directory.

```sh
flock -x /tmp/small-trader-heavy.lock bash docs/qualification/android-jan2/reproduce.sh /absolute/new/directory
```

Review the Gradle output and JUnit XML in `src/app/build/test-results/testDebugUnitTest`. The two Kotlin files are under `src/app/build/generated/ksp`. Compiled classes are under `src/app/build/intermediates/built_in_kotlinc`. The paired test classes compile here. They are excluded from execution. The separate [historical paired evidence](../combined/README.md) applies only to its recorded revisions.

## Generation and recovery

A previous compiler log showed an AWT callback in `BinaryFileTypeDecompilers` accessing the file document manager after the application became unavailable. Inspection of the embedded KSP code identified a deferred reload callback consistent with a teardown race. The cause of that timing is unconfirmed. No exception filter or dependency change was applied. All fresh archives started without build outputs, disabled build and configuration caches and used the existing toolchain with KSP 2.3.5, Kotlin 2.2.10, AGP 9.1.1 and Room 2.7.0.

The first archive (`4ae84b292e23d976426577826348433bc22bad19`) passed 251 of 252 tests. Arabic camera retake failed after the English case. The test now attaches the declared FileProvider in each Robolectric application to reset its authority cache and verifies the URI before returning a camera result. The second archive (`b504f651`) stopped in main Kotlin compilation on an invalid photo state delegate. The final archive uses explicit mutable state access and includes further cancellation, decimal detail, backup preservation, encrypted pending command and advisory credit coverage.

The [offline recovery plan](../offline-upgrade.md) separates versions 1 and 2 migration from version 3 reopen. Times in the report are elapsed host JUnit case times, including setup and assertions. They cannot establish device startup speed or performance improvements. Host tests use synthetic data and test encryption. Hardware-backed key retention, an installed APK upgrade, physical camera behavior and production reconciliation remain unverified.

## Scope

Invoice tests use generated camera-size JPEGs, EXIF rotation, reverse completions, interruption and retry. Preview pixels are checked against the decoded outbound bytes. English and Arabic controls require an explicit send to request document review. Supplier and number corrections are local. Payment remains unverified and this step never posts a financial command. Separate Assistant tests exercise deliberate approval and recovery. The standard checkout checks apply only to the combined tree. Laravel retains posting authority and the feature gates remain unchanged.

## Initial combined result

The pre-correction run combined Android 851fb962 with 38de8c2a. [Suite and output details](891b68f4.json) cover 315 passes, one failure and zero skips. All 32 tasks ran in 11 minutes 54 seconds. ProductionSaleRecoveryTest line 114 still expected a refused review after the advisory credit change. The [hosted #43 job](https://github.com/Bassamalsaqqa/small-trader-android/actions/runs/53221466342/job/164812896471) also failed that assertion and a second one in ExampleUnitTest outside this local filter. Its two AWT exceptions match the earlier trace at FileDocumentManager.java line 35 and BinaryFileTypeDecompilers.java line 29. Neither of the first two completed local test runs emitted that exception. All seven file hashes matched across the two clean generations.

| Input | Outbound dimensions | JPEG bytes | PHP GD quality 88 bytes |
| --- | --- | ---: | ---: |
| 4032 × 3024 under 2 MiB | 2016 × 1512 | 29,823 | 57,840 |
| 6000 × 4500 above 2 MiB | 2800 × 2100 | 1,915,137 | 1,640,058 |

The local GD check decoded the prepared files with imagecreatefromjpeg and encoded them with imagejpeg at quality 88. It does not establish server acceptance. The generated invoices include four Arabic lines, Latin and Arabic-Indic decimal marks and seeded noise on the larger image. No real invoice was used.

## Corrected qualification

[Standalone Android](918107ad.json) at commit `12959c35` passed 85/85 with zero skips in 8 minutes 39 seconds. The [combined result](807c35fb.json) on the inputs above passed 388/388 with zero skips in 13 minutes 11 seconds. The XML includes both checkoutTenderAndCompletion_exactLargerShortfallCreditAndRetry_behaveTruthfully and partialRequiresConnectivityAndRefreshesCreditAfterLostReply. Hosted [#43 Verify](https://github.com/Bassamalsaqqa/small-trader-android/actions/runs/53225160001) covers its own revision.

Both completed builds executed all 32 tasks. Neither logged a background exception. The seven hashes from the combined run match the first fresh generation. The five outbox tests took 3.359 seconds together. The populated v1 and v2 cases took 46 and 70 ms and the same-schema case took 63 ms. Repeated failed opens with preservation took 3.126 seconds. The empty incompatible table case took 45 ms.

The two prepared JPEGs were identical across the initial and corrected combined runs. SHA-256 values are `9f1ba641f69f1c563e2e6f0363178d4bd603a5d50c8e19a87f56e379e14250f2` for 4032 and `9c670024b88c3327bfe28fce678e1f96a4cde3b58b82cd74b220775b732edaaf` for 6000. These hashes describe this host and rendering environment.

[Customer history](../../../contracts/assistant/customer_history/v1/README.md) is an optional response extension. Host checks cover customer selection, shop-day validation, prior-month rollover, permission changes, expiry, interruption and explicit code correction. Cancellation uses status only. English and Arabic Compose checks exercise controls at 320dp and 200% text with injected state. Transport and UI checks are separate. No new server pairing, real messaging or device run is claimed.

The portable supervisor termination regression and this evidence were finalized after the application tests. No application code changed in the documentation update. Verify this directory with `sha256sum -c SHA256SUMS`.
