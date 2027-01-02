# Isolated Android and Account checks, 1 January 2027

[Historical result](proof.json) covers exactly Android tree `d7954d93` and Account tree `d74af9b1`. Three synthetic loopback workflows passed without skips. The four fresh and saved SKU and barcode cases rejected 14 conflicting edits, preserved review state and recovered exact retries. Only the intended two saved drafts persisted. No unintended posting occurred. Account confirmed the same database process, identical nine-schema inventories and clean shutdown.

This result excludes installed UI, upgrades, live providers and later revisions. A background KSP exception appeared during precompilation despite its zero exit. All three test classes executed. Hosted checks on individual branches do not qualify this combination.

## Evidence mapping

Run these commands from this directory with both historical Android input commits available locally.

```sh
sha256sum -c SHA256SUMS
python3 verify.py
python3 test-supervisor.py
bash prepare.sh /absolute/new/private/directory
```

Each key in `proof.json.checksums` names its file under [evidence](evidence). The three JSON files are byte-identical. The three original JUnit hashes refer to private originals. Public XML replaces only the hostname with “redacted”. SHA256SUMS records the public hashes. The original [harness manifest](historical.sha256) matches the proof's harness digest. The [portable manifest](h/harness.sha256) differs for backend.php, add.gradle, locked.sh and run-guarded-pair.sh because checkout paths, disposable commit inputs and private credential file location are parameterized. The portable supervisor also rechecks remote heads at START and retains the lock through ordinary termination signals and child exit. The test code and other driver files match exactly.

The original proof SHA-256 is `e2fbc63500f0bc29e91c81fc96f420d5f65a5cf3922b40212de9c58c3ca53403`. The original harness manifest hashes to `16356066c960885fb027a71e3c16a75daf4ec8829c86e6b555691b64799607c4` and the portable one to `05ecca8128e22e9513e6021ad6b6f36221179c367a4c9fc2f52287f448adc2f2`. Only the original was used in the paired run. The portable changes were checked offline, including a simulated stale head and supervisor termination.

## Reproduction boundary

Preparation uses a temporary Git index and the reviewed caption commit to verify the Android tree. It materializes the supplemental driver against the pinned original and checks PHP and shell syntax. It never starts services. The Account inputs and patch are recorded separately in the proof. A live rerun requires the matching independently reconstructed Account tree, compatible dependencies and explicit coordination.

For an authorized synthetic rerun, supply separate clean disposable Git copies named android and account beside the generated h directory. Set ANDROID_ORIGIN_CHECKOUT and ACCOUNT_ORIGIN_CHECKOUT to trusted repositories with the original remote branches, and SYNTHETIC_PASSWORD_FILE to the private file provided by the test database owner. Keep the output directory private. Run `bash h/locked.sh ANDROID_COMMIT ACCOUNT_COMMIT` there with the full disposable commit IDs. The wrapper refuses changed upstream heads and mismatched source trees. A later integration needs a newly reviewed set of pins.

Wait for HELD. Only after the database owner verifies the dedicated synthetic loopback listener on 3342 and records inventory, enter START. At STOP request shutdown and retain the lock until the owner confirms unchanged inventory, process continuity and complete shutdown. Then enter RELEASE. Never publish raw working files, credentials or logs.
