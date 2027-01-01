#!/usr/bin/env bash
# Build the public copy of this repo: the current tracked files only, in ONE fresh commit (no old
# history, which still has personal data), authored with the GitHub noreply address, then scan it
# for secrets. Nothing is pushed: pushing is a separate, deliberate step.
#
#   tools/export-public.sh [target-dir]      (default: ../lyfra-public)
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
out="${1:-$here/../lyfra-public}"
name="${PUBLIC_AUTHOR_NAME:-Shubhang Borkar}"
email="${PUBLIC_AUTHOR_EMAIL:-Shubhangborkar@users.noreply.github.com}"

if [ -e "$out/.git" ] && [ -n "$(git -C "$out" log --oneline 2>/dev/null | head -1)" ]; then
  echo "$out already has a git history; pass an empty directory" >&2; exit 1
fi
# Only committed files are exported: anything uncommitted would be silently missing from the public copy.
[ -z "$(git -C "$here" status --porcelain)" ] || { echo "Uncommitted changes: commit them first." >&2; exit 1; }
mkdir -p "$out"
git -C "$here" archive --format=tar HEAD | tar -x -C "$out"

# Local tool settings for this machine only.
rm -rf "$out/.claude"
# Store screenshots are added by hand at listing time, from made-up data only: never from this repo.
rm -rf "$out/fastlane/metadata/android/en-US/images"

# GitHub Actions workflows live in tools/github-workflows (the private repo's token can't push workflows).
mkdir -p "$out/.github/workflows" && cp "$out"/tools/github-workflows/*.yml "$out/.github/workflows/"

# Account-specific values become placeholders.
sed -i 's/^id = "[0-9a-f]\{32\}"/id = "<your KV namespace id: npx wrangler kv namespace create UPDATES>"/' "$out/relay/wrangler.toml"
sed -i 's/^id = "[0-9a-f]\{32\}"/id = "<your KV namespace id>"/' "$out/relay/wrangler.trial.toml"
sed -i '1,5s/^name = .*/name = "lyfra-relay"/' "$out/relay/wrangler.toml"   # the Worker's name only, not the bindings further down
sed -i 's#process.env.LYFRA_PRIVATE_REPO || "[^"]*"#process.env.LYFRA_PRIVATE_REPO || "<owner>/<private-repo>"#' "$out/tools/gh-release.mjs"
grep -q '^name = "PHONE"' "$out/relay/wrangler.toml" || { echo "relay/wrangler.toml lost its PHONE binding" >&2; exit 1; }
sed -i 's#^FEEDBACK_REPO = .*#FEEDBACK_REPO = "<owner>/<private-feedback-repo>"#' "$out/relay/wrangler.toml"

cd "$out"
git init -q -b main
git add -A
GIT_AUTHOR_NAME="$name" GIT_AUTHOR_EMAIL="$email" GIT_COMMITTER_NAME="$name" GIT_COMMITTER_EMAIL="$email" \
  git -c user.name="$name" -c user.email="$email" commit -q -m "Lyfra public beta"
echo "Public copy: $out ($(git ls-files | wc -l) files, 1 commit)"

if command -v trufflehog >/dev/null; then
  trufflehog git "file://$out" --no-update --fail --results=verified,unknown && echo "trufflehog: no secrets found"
else
  echo "trufflehog not installed: scan before pushing" >&2
fi
