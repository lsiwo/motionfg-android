#!/usr/bin/env python3
"""Source guard for public-repository hygiene, website assets and release version parity."""
from html.parser import HTMLParser
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
IGNORE = (ROOT / ".gitignore").read_text(encoding="utf-8")
GRADLE = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
UNIX_BUILD = (ROOT / "build.sh").read_text(encoding="utf-8")
WINDOWS_BUILD = (ROOT / "tools/build_legacy.ps1").read_text(encoding="utf-8")
ANDROID_WORKFLOW = (ROOT / ".github/workflows/android.yml").read_text(encoding="utf-8")
PAGES_WORKFLOW = (ROOT / ".github/workflows/pages.yml").read_text(encoding="utf-8")

def require(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)

# Local IDE/build output, signing keys, package artifacts and device diagnostics stay out of Git.
for pattern in (".gradle/", ".idea/", ".kotlin/", "**/build/", "local.properties", "*.apk", "*.aab", "*.p12", "*.jks", "*.keystore", ".env", "/profile-captures/**", "!/profile-captures/README.md", "/out/"):
    require(pattern in IGNORE, f"Missing public-repository ignore rule: {pattern}")
require((ROOT / "profile-captures/README.md").is_file(), "Keep the privacy guidance while excluding raw device captures")
require(not list((ROOT / "app/java").rglob("tests/*.java")),
        "Java smoke tests must stay under /tests and must not be compiled into the production APK")

# Version metadata must agree across Gradle, legacy builders and release CI.
require(re.search(r'\bversionCode\s*=\s*28\b', GRADLE) is not None, "Gradle versionCode must be 28")
require('versionName = "1.1.1"' in GRADLE, "Gradle versionName must be 1.1.1")
require('--version-code 28 --version-name "1.1.1"' in UNIX_BUILD, "Unix legacy build version must match")
require("'--version-code', '28', '--version-name', '1.1.1'" in WINDOWS_BUILD, "Windows legacy build version must match")
require('test "$GITHUB_REF_NAME" = "v1.1.1"' in ANDROID_WORKFLOW, "Release workflow must pin the matching tag")

# Check local website resource references and require a Pages workflow.
class Assets(HTMLParser):
    def __init__(self):
        super().__init__()
        self.paths = []
    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        for key in ("src", "href"):
            value = attrs.get(key, "")
            if value and not value.startswith(("https://", "http://", "#", "mailto:", "data:")):
                self.paths.append(value.split("#", 1)[0].split("?", 1)[0])

parser = Assets()
parser.feed((ROOT / "website/index.html").read_text(encoding="utf-8"))
for relative in parser.paths:
    require((ROOT / "website" / relative).is_file(), f"Missing local website asset: {relative}")
for path in ("website/index.html", "website/assets/site.css", "website/assets/site.js", "website/assets/icon.svg", "GITHUB-PUBLISH-RU.md", "SECURITY.md", "docs/ARCHITECTURE.md", "docs/DEVICE-VALIDATION-RU.md"):
    require((ROOT / path).is_file(), f"Missing public project resource: {path}")
require("actions/deploy-pages@" in PAGES_WORKFLOW and 'path: website' in PAGES_WORKFLOW, "GitHub Pages workflow must deploy the static website directory")
require("Settings → Pages" in (ROOT / "GITHUB-PUBLISH-RU.md").read_text(encoding="utf-8"), "Publishing guide must describe enabling Pages")

print("PublicRepositoryHygieneSmokeTest: PASS")
