#!/usr/bin/env python3
"""Import a CI PKCS#12 into a disposable macOS keychain without secret argv."""

import base64
import binascii
import os
from pathlib import Path
import secrets
import subprocess
import sys


def token(value):
    if not value or any(ord(c) < 32 or ord(c) == 127 for c in value):
        raise ValueError("unsupported keychain input")
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"') + '"'


def security(words):
    # Apple's -i mode parses one command from stdin in-process; no shell,
    # terminal echo, command log, or password in the OS process arguments.
    line = (" ".join(token(word) for word in words) + "\n").encode()
    if len(line) >= 4096:
        raise ValueError("keychain command exceeds parser limit")
    result = subprocess.run(
        ["/usr/bin/security", "-i", "-q"],
        input=line,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        env={"PATH": "/usr/bin:/bin", "LANG": "C"},
        timeout=20,
        check=False,
    )
    if result.returncode:
        raise RuntimeError(f"temporary keychain operation failed: {words[0]}")


def main():
    if len(sys.argv) != 3:
        raise SystemExit("usage: import-signing-identity.py NEW_KEYCHAIN STAGING_DIRECTORY")
    keychain = str(Path(sys.argv[1]).resolve())
    identity = Path(sys.argv[2]).resolve() / "identity.p12"
    try:
        encoded = os.environ.pop("MACOS_SIGNING_P12")
        password = os.environ.pop("MACOS_SIGNING_P12_PASSWORD")
        kp = secrets.token_hex(32)
        # Validate before creating the keychain; do not print any input.
        token(password)
        material = base64.b64decode(encoded, validate=True)
        if not 0 < len(material) <= 1024 * 1024:
            raise ValueError("unexpected PKCS#12 size")
        with identity.open("xb") as f:
            f.write(material)
        identity.chmod(0o600)
        security(["create-keychain", "-p", kp, keychain])
        security(["unlock-keychain", "-p", kp, keychain])
        security(["import", str(identity), "-f", "pkcs12", "-k", keychain, "-P", password, "-T", "/usr/bin/codesign"])
        security(["set-key-partition-list", "-S", "apple-tool:,apple:", "-s", "-k", kp, keychain])
    except (KeyError, OSError, ValueError, binascii.Error, RuntimeError, subprocess.TimeoutExpired):
        # Some parsers echo invalid input on failure. Never return their raw output.
        raise SystemExit("Could not initialize the temporary signing keychain") from None
    finally:
        identity.unlink(missing_ok=True)


if __name__ == "__main__":
    main()
