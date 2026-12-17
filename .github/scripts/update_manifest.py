#!/usr/bin/env python3
"""
Updates the 'app' section of update-manifest.json for a new Zorak HQs release
while strictly preserving existing top-level sections such as 'donation',
'sources', 'adblock', and 'schemaVersion'.
"""

import argparse
import json
from pathlib import Path

RAW_BASE_URL = "https://raw.githubusercontent.com/gabrielzxaa-bit/zorak-hqs/main/"
DEFAULT_RANKING_API_URL = "https://zorak-ranking-api.gabrielzxaa.workers.dev"


def update_manifest_dict(
    existing: dict,
    version_code: int,
    version_name: str,
    mandatory: bool,
    changelog: str,
    apk_url: str,
    sha256: str,
) -> dict:
    updated = dict(existing) if isinstance(existing, dict) else {}
    updated.setdefault("schemaVersion", 1)

    app_section = dict(updated.get("app") or {})
    app_section["versionCode"] = int(version_code)
    app_section["versionName"] = version_name.strip()
    app_section["mandatory"] = bool(mandatory)
    app_section["changelog"] = changelog.strip()
    app_section["apkUrl"] = apk_url.strip()
    app_section["sha256"] = sha256.strip().lower()
    updated["app"] = app_section

    if "sources" not in updated or not isinstance(updated["sources"], dict):
        updated["sources"] = {
            "version": 1,
            "changelog": "Pacote inicial de fontes declarativas JSON sincronizado com o Zorak HQs.",
            "url": f"{RAW_BASE_URL}sources.json",
        }

    if "adblock" not in updated or not isinstance(updated["adblock"], dict):
        updated["adblock"] = {
            "version": 1,
            "url": f"{RAW_BASE_URL}adblock-hosts.txt",
        }

    if "ranking" not in updated or not isinstance(updated["ranking"], dict):
        updated["ranking"] = {
            "enabled": True,
            "apiBaseUrl": DEFAULT_RANKING_API_URL,
        }

    # Existing 'donation', 'ranking' (and any other custom top-level keys) remain untouched in `updated`.
    return updated


def parse_bool(value: str) -> bool:
    return value.strip().lower() in {"1", "true", "yes", "y", "on"}


def main() -> None:
    parser = argparse.ArgumentParser(description="Update Zorak HQs update-manifest.json")
    parser.add_argument("--manifest", required=True, help="Path to update-manifest.json")
    parser.add_argument("--version-code", required=True, type=int)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--mandatory", default="false")
    parser.add_argument("--changelog", default="")
    parser.add_argument("--apk-url", required=True)
    parser.add_argument("--sha256", required=True)
    args = parser.parse_args()

    manifest_path = Path(args.manifest)
    if manifest_path.exists():
        existing = json.loads(manifest_path.read_text(encoding="utf-8"))
    else:
        existing = {}

    updated = update_manifest_dict(
        existing=existing,
        version_code=args.version_code,
        version_name=args.version_name,
        mandatory=parse_bool(args.mandatory),
        changelog=args.changelog,
        apk_url=args.apk_url,
        sha256=args.sha256,
    )

    manifest_path.write_text(
        json.dumps(updated, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )


if __name__ == "__main__":
    main()
