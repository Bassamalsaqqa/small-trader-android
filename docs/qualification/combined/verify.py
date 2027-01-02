"""Verify the historical public evidence without starting either application."""
from pathlib import Path
import hashlib
import json
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parent
proof = json.loads((root / "proof.json").read_text())


def checksum(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def require(condition, name):
    if not condition:
        raise ValueError(name)


require(checksum(root / "historical.sha256") == proof["harness"], "original harness")
for name, expected in proof["checksums"].items():
    path = root / "evidence" / name
    if name.endswith(".xml"):
        # The private machine name was removed. SHA256SUMS covers the public copy.
        suite = ET.parse(path).getroot()
        require(suite.get("hostname") == "redacted", name)
        require(proof["tests"][name] == {key: int(suite.get(key))
                for key in ("tests", "skipped", "errors", "failures")}, name)
        require(len(suite.findall("testcase")) == 1 and not any(
            suite.findall(".//" + tag) for tag in ("failure", "error", "skipped")), name)
    else:
        require(checksum(path) == expected, name)

pins = json.loads((root / "evidence/source-pins.json").read_text())
require(pins["android"] == proof["disposable_android"], "Android")
require(pins["backend"] == proof["disposable_account"], "Account")
assistant = json.loads((root / "evidence/assistant-proof.json").read_text())
require(all(assistant[key] == value for key, value in proof["assistant"].items()), "Assistant")
require(json.loads((root / "evidence/reselect-proof.json").read_text()) == proof["scenarios"], "reselection")
print("Three reports, source pins, workflow results and harness provenance verified")
