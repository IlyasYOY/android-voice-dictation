#!/usr/bin/env python3
"""Extract only the plain application tree that our unsigned macOS job produces."""

import os
from pathlib import Path
import shutil
import stat
import sys
import unicodedata
import zipfile

APP = "Voice Dictation.app"
EXECUTABLE = (APP, "Contents", "MacOS", "VoiceDictation")
PLIST = (APP, "Contents", "Info.plist")
MAX_BYTES = 128 * 1024 * 1024
MAX_ENTRIES = 2048


def safe_name(name):
    if not name or "\\" in name or len(name) > 500 or any(ord(c) < 32 or ord(c) == 127 for c in name):
        raise ValueError("invalid archive name")
    parts = tuple(name.rstrip("/").split("/"))
    if parts[0] != APP or any(part in ("", ".", "..") for part in parts):
        raise ValueError("unexpected archive path")
    if len(parts) > 12:
        raise ValueError("archive path is too deep")
    return parts


def key_for(parts):
    return tuple(unicodedata.normalize("NFD", part).casefold() for part in parts)


def unpack(archive, dest):
    with zipfile.ZipFile(archive) as data:
        items = data.infolist()
        if not items or len(items) > MAX_ENTRIES:
            raise ValueError("unexpected archive size")
        names = {}
        approved = []
        total = 0
        for member in items:
            if member.orig_filename != member.filename or member.flag_bits & 1:
                raise ValueError("unsupported archive member")
            path = safe_name(member.filename)
            total += member.file_size
            if total > MAX_BYTES:
                raise ValueError("archive exceeds the checked size limit")
            mode = stat.S_IFMT(member.external_attr >> 16)
            directory = member.is_dir()
            if mode not in (0, stat.S_IFDIR if directory else stat.S_IFREG):
                raise ValueError("links or special files are not permitted")
            # ditto can encode resource forks or extended attributes as
            # AppleDouble sidecars. Never restore those in a signing job.
            if not directory and path[-1].startswith("._"):
                continue
            if len(path) >= 2 and path[1] != "Contents":
                raise ValueError("unexpected app layout")
            if len(path) >= 3 and path[2] not in ("Info.plist", "MacOS", "Resources", "_CodeSignature"):
                raise ValueError("unexpected app content")
            if len(path) >= 4 and path[2] == "MacOS" and path != EXECUTABLE:
                raise ValueError("unexpected executable")
            for n in range(1, len(path) + 1):
                partial = path[:n]
                key = key_for(partial)
                previous = names.setdefault(key, (partial, None))
                if previous[0] != partial or (n < len(path) and previous[1] is False):
                    raise ValueError("ambiguous or colliding archive path")
                if n == len(path):
                    if previous[1] is not None:
                        raise ValueError("duplicate archive member")
                    names[key] = (partial, directory)
            approved.append((member, path, directory))
        if any(names[key_for(path[:n])][1] is False
               for _, path, _ in approved for n in range(1, len(path))):
            raise ValueError("file cannot be an archive directory")
        for required in (EXECUTABLE, PLIST):
            if names.get(key_for(required)) != (required, False):
                raise ValueError("app executable or Info.plist is missing")
        dest.mkdir(mode=0o700)
        for member, parts, directory in approved:
            path = dest.joinpath(*parts)
            if directory:
                path.mkdir(parents=True, exist_ok=True)
            else:
                path.parent.mkdir(parents=True, exist_ok=True)
                with data.open(member) as src, path.open("xb") as dst:
                    shutil.copyfileobj(src, dst)
                os.chmod(path, 0o755 if parts == EXECUTABLE else 0o644)


def unwrap(archive, output):
    """Copy exactly one named member from the outer GitHub artifact ZIP."""
    with zipfile.ZipFile(archive) as data:
        items = data.infolist()
        if len(items) != 1:
            raise ValueError("unexpected GitHub artifact layout")
        item = items[0]
        if item.orig_filename != "Voice-Dictation-macOS-arm64.zip":
            raise ValueError("unexpected GitHub artifact member")
        if item.flag_bits & 1 or stat.S_IFMT(item.external_attr >> 16) not in (0, stat.S_IFREG):
            raise ValueError("unsafe GitHub artifact member")
        if not 0 < item.file_size <= MAX_BYTES:
            raise ValueError("unexpected GitHub artifact member size")
        with data.open(item) as src, output.open("xb") as dst:
            shutil.copyfileobj(src, dst)


def main():
    try:
        if len(sys.argv) == 4 and sys.argv[1] == "--unwrap":
            unwrap(Path(sys.argv[2]), Path(sys.argv[3]))
        elif len(sys.argv) == 3:
            unpack(Path(sys.argv[1]), Path(sys.argv[2]))
        else:
            raise SystemExit("usage: unpack-signing-artifact.py [--unwrap] ZIP NEW_DESTINATION")
    except (OSError, RuntimeError, ValueError, zipfile.BadZipFile) as error:
        raise SystemExit(f"Artifact rejected: {error}") from error


if __name__ == "__main__":
    main()
