#!/usr/bin/env python3
"""Minimal hosted-runner search-list registration and identity verification."""

import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys


def call(*arguments):
    return subprocess.run(
        ["/usr/bin/security", *arguments],
        capture_output=True,
        text=True,
        check=True,
        timeout=15,
    ).stdout


def main():
    args = sys.argv[1:]
    if len(args) == 3 and args[0] == "verify":
        _, digest, keychain = args
        if not re.fullmatch(r"[A-F0-9]{40}", digest):
            raise SystemExit("Expected signing certificate fingerprint is malformed")
        # Keep diagnostics boolean-only: ignore names of any unrelated identities.
        found = call("find-identity", "-p", "codesigning", keychain)
        valid = call("find-identity", "-v", "-p", "codesigning", keychain)
        present = re.search(r"\b" + digest + r"\b", found, re.I) is not None
        trusted = re.search(r"\b" + digest + r"\b", valid, re.I) is not None
        print(f"Temporary signing identity: present={present}, policy-valid={trusted}")
        if not present and not trusted:
            raise SystemExit("Expected identity not listed in the temporary keychain")
        return
    if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted":
        raise SystemExit("Refusing to change the keychain search list outside a GitHub-hosted runner")
    if len(args) == 3 and args[0] == "register":
        _, state, keychain = args
        before = shlex.split(call("list-keychains", "-d", "user"))
        root = Path(os.environ["RUNNER_TEMP"]).resolve()
        key = Path(keychain).resolve()
        if not key.is_relative_to(root) or not key.exists():
            raise SystemExit("Not a temporary signing keychain")
        with Path(state).open("x") as file:
            json.dump(before, file)
        call("list-keychains", "-d", "user", "-s", str(key), *(p for p in before if p != str(key)))
    elif len(args) == 2 and args[0] == "restore":
        before = json.loads(Path(args[1]).read_text())
        if not isinstance(before, list) or any(not isinstance(p, str) or not p.startswith("/") for p in before):
            raise SystemExit("Invalid saved search list")
        call("list-keychains", "-d", "user", "-s", *before)
    else:
        raise SystemExit("Invalid temporary search-list operation")


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.CalledProcessError, subprocess.TimeoutExpired):
        raise SystemExit("Temporary signing keychain check failed") from None
