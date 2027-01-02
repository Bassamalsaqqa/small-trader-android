"""No service or shared lock. Exercise only the portable supervisor control flow."""
import fcntl
import os
from pathlib import Path
import signal
import subprocess
import tempfile
import time

source = Path(__file__).with_name("h").joinpath("locked.sh").read_text()
control = source[source.index("verify_sources\ncheck_heads\nexec 9>"):]
with tempfile.TemporaryDirectory() as directory:
    root = Path(directory)
    control = control.replace("/tmp/small-trader-heavy.lock", "test.lock")
    (root / "test.sh").write_text("""set -euo pipefail
h=$PWD
native=x
web=y
verify_sources() { true; }
check_heads() { test ! -e stale; }
""" + control)
    (root / "run-choice-pair.sh").write_text("touch started; exit 6\n")
    for stale in (False, True):
        child = subprocess.Popen(["bash", "test.sh"], cwd=root, stdin=subprocess.PIPE,
                                 stdout=subprocess.PIPE, text=True, start_new_session=True)
        try:
            assert child.stdout.readline().strip() == "HELD"
            if stale:
                (root / "stale").touch()
            child.stdin.write("START\n")
            child.stdin.close()
            assert child.stdout.readline().strip() == ("STOP 1" if stale else "STOP 6")
            assert (root / "started").exists() != stale
            time.sleep(0.2)
            os.killpg(child.pid, signal.SIGTERM)
            time.sleep(0.3)
            assert child.poll() is None, "supervisor exited on group TERM after EOF"
            with (root / "test.lock").open() as lock:
                try:
                    fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                except BlockingIOError:
                    pass
                else:
                    raise AssertionError("premature lock release")
        finally:
            if child.poll() is None:
                os.killpg(child.pid, signal.SIGKILL)
            child.wait(timeout=5)
            (root / "started").unlink(missing_ok=True)
print("Group TERM after EOF and stale START guards passed")
