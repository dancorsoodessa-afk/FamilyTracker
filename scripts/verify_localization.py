#!/usr/bin/env python3
"""Validate offline localization assets and AppLocalization language registry."""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets"
SOURCE = ROOT / "app" / "src" / "main" / "java" / "ru" / "moyasemya" / "familytracker" / "AppLocalization.kt"
EXPECTED = {
    "ar", "de", "en", "es", "fr", "hi", "id", "it", "ja", "ko",
    "nl", "pl", "pt", "ro", "th", "tr", "uk", "vi", "zh-CN",
}
errors: list[str] = []
files = sorted(ASSETS.glob("localization_*.json"))
found = {p.stem.removeprefix("localization_") for p in files}
if found != EXPECTED:
    errors.append(f"language assets mismatch: missing={sorted(EXPECTED-found)}, extra={sorted(found-EXPECTED)}")

tables: dict[str, dict[str, str]] = {}
for path in files:
    code = path.stem.removeprefix("localization_")
    try:
        table = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        errors.append(f"{path.name}: invalid JSON: {exc}")
        continue
    if not isinstance(table, dict) or not all(isinstance(k, str) and isinstance(v, str) for k, v in table.items()):
        errors.append(f"{path.name}: expected a JSON object containing only string keys and values")
        continue
    tables[code] = table
    if any(not value.strip() for value in table.values()):
        errors.append(f"{path.name}: empty translation value")
    if any("ZXQITEM" in value for value in table.values()):
        errors.append(f"{path.name}: leaked ZXQITEM extraction marker")

base = tables.get("en")
if base is None:
    errors.append("localization_en.json is missing or invalid")
else:
    base_keys = set(base)
    for code, table in tables.items():
        missing = base_keys - set(table)
        extra = set(table) - base_keys
        if missing or extra:
            errors.append(f"{code}: key mismatch; missing={len(missing)}, extra={len(extra)}")
        for key in base_keys & set(table):
            source_tokens = re.findall(r"QZVAR\\d+QZ", key)
            translated_tokens = re.findall(r"QZVAR\\d+QZ", table[key])
            if sorted(source_tokens) != sorted(translated_tokens):
                errors.append(f"{code}: placeholder mismatch for {key!r}")

try:
    registry = SOURCE.read_text(encoding="utf-8")
    registered = set(re.findall(r'Language\\("([^"]+)"', registry))
    if registered != EXPECTED | {"ru"}:
        errors.append(f"AppLocalization language registry mismatch: missing={sorted((EXPECTED|{'ru'})-registered)}, extra={sorted(registered-(EXPECTED|{'ru'}))}")
except Exception as exc:
    errors.append(f"cannot read AppLocalization registry: {exc}")

if errors:
    print("\n".join(f"ERROR: {item}" for item in errors))
    sys.exit(1)

print(f"Localization OK: {len(EXPECTED)+1} languages (Russian + {len(EXPECTED)} assets), {len(base)} keys per language, placeholders consistent.")
