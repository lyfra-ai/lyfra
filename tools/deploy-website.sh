#!/usr/bin/env bash
# Publishes website/ to GitHub Pages (the lyfra-ai organization's site), with an APK as downloads/lyfra-latest.apk.
# This makes the website PUBLIC. Run it only when the owner has said to launch:
#
#   tools/deploy-website.sh --launch <path/to/lyfra-x.y.z.apk>
#
# Needs the public repo <org>/<org>.github.io to exist (create it empty on GitHub at launch; Pages serves its main branch).
# Only the built site goes there, in commits authored with the noreply address. Never force-pushes.
set -euo pipefail
[ "${1:-}" = "--launch" ] || { echo "Refusing: this publishes the website. Use --launch <apk> only after the owner's go-ahead." >&2; exit 1; }
apk="${2:?give the APK to publish}"; [ -f "$apk" ] || { echo "no such file: $apk" >&2; exit 1; }
here="$(cd "$(dirname "$0")/.." && pwd)"; cd "$here"
host="$(python3 -c 'import json,urllib.parse as u;print(u.urlparse(json.load(open("website/site.json"))["url"]).hostname)')"
org="${host%%.*}"; pages="https://github.com/$org/$host.git"

# Only an APK signed with the release key is ever published (the fingerprint is public: it is in every release's notes).
CERT="1e4c5e54d0a871e242209875f3b501177075ff46af0d3a58b43deb31842de9bf"
AS="$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/* 2>/dev/null | sort -V | tail -1)/apksigner"
[ -x "$AS" ] || { echo "apksigner not found (set ANDROID_HOME): can't check the APK's signature." >&2; exit 1; }
got="$("$AS" verify --print-certs "$apk" | awk -F': ' '/certificate SHA-256 digest/{print $2; exit}')"
[ "$got" = "$CERT" ] || { echo "Refusing: $apk is not signed with the release key." >&2; exit 1; }

python3 tools/build-site.py
dl=website/downloads
rm -f "$dl"/lyfra-*.apk
cp "$apk" "$dl/lyfra-latest.apk"   # one APK on the site; versioned files live on the repository's releases
(cd "$dl" && sha256sum lyfra-*.apk > SHA256SUMS.txt && cat SHA256SUMS.txt)

# Publish a copy without the build settings and notes (site.json holds the repo owner's name).
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
cp -r website/. "$out/"; rm -f "$out/site.json" "$out/README.md"
# The Pages repository gets its own short README that points at the main repository.
cp tools/site-readme/README.md "$out/README.md"
# Last check: nothing personal in what gets published.
# The owner's name may appear only inside the support link he asked for (buymeacoffee.com/shubhang).
if grep -rioaE ".{0,24}(shubhang|borkar)" "$out" | grep -viE "buymeacoffee\.com/shubhang$"; then echo "Refusing: the owner's name appears in the lines above." >&2; exit 1; fi
# Pages serves files as they are (no Jekyll), and the site must not be larger than GitHub allows per file.
touch "$out/.nojekyll"
[ "$(stat -c %s "$out/downloads/lyfra-latest.apk")" -lt 100000000 ] || { echo "Refusing: the APK is over GitHub's 100 MB file limit." >&2; exit 1; }
work="$(mktemp -d)"; trap 'rm -rf "$out" "$work"' EXIT
git clone -q "$pages" "$work/site" || { echo "Create the public repo $org/$host on GitHub first." >&2; exit 1; }
cd "$work/site"; git checkout -q -B main
find . -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} +
cp -r "$out"/. .
git add -A
mail="${PUBLIC_AUTHOR_EMAIL:-lyfra-ai@users.noreply.github.com}"
GIT_AUTHOR_NAME=Lyfra GIT_AUTHOR_EMAIL="$mail" GIT_COMMITTER_NAME=Lyfra GIT_COMMITTER_EMAIL="$mail" git commit -q -m "Lyfra website, $(basename "$apk" .apk)"
git push -q origin main
echo "Published: https://$host/ (first time: repo Settings → Pages → Deploy from branch main, / root)"
