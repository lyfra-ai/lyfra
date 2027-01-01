# Releasing Lyfra

Public builds are made by GitHub Actions (`.github/workflows/release.yml`; in the private repo it is kept in `tools/github-workflows/` and `tools/export-public.sh` puts it in place), signed with the Lyfra release
key, and published on GitHub Releases with `SHA256SUMS.txt`, the signing certificate's fingerprint and a
build-provenance attestation. Obtainium installs and updates from those releases.

## One-time setup

1. **Create the release key** on your own machine, outside the repository (keep it and its password backed
   up somewhere private: losing it means users must uninstall to get updates).

   ```bash
   mkdir -p ~/lyfra-signing-key && keytool -genkeypair -keystore ~/lyfra-signing-key/lyfra-release.jks -storetype PKCS12 -alias lyfra -keyalg RSA -keysize 4096 -validity 12775 -dname "CN=Lyfra"
   ```

   Every build people install must be signed with this one key, your own phone's builds included
   (`~/.lyfra/signing.properties` points `tools/release.sh` at it). Android refuses an update signed with
   a different key, so changing keys later means uninstalling and restoring from a backup.

2. **Add the repository secrets** (Settings → Secrets and variables → Actions → New repository secret):

   | Secret | Value |
   |---|---|
   | `SIGNING_KEYSTORE_B64` | output of `base64 -w0 ~/lyfra-signing-key/lyfra-release.jks` |
   | `SIGNING_STORE_PASSWORD` | the keystore password |
   | `SIGNING_KEY_ALIAS` | `lyfra` |
   | `SIGNING_KEY_PASSWORD` | the key password (same as the store password for PKCS12) |

   Two optional repository **variables** (same page, Variables tab) build an address into every copy of the app.
   Both point at the trial relay (`relay/src/trial`, deployed with `relay/wrangler.trial.toml` on its own
   Cloudflare account), never at a personal relay:

   | Variable | Effect when set |
   |---|---|
   | `TRIAL_URL` | the app offers "Try free for 2 weeks" on that relay |
   | `FEEDBACK_URL` | the Feedback page sends there, and it files a GitHub issue |

   Unset, no address is in the app: no trial is offered, the Feedback page sends to the relay each person
   set up themselves, and public feedback comes in as GitHub Issues.

3. Settings → Actions → General: allow GitHub Actions; workflow permissions "Read repository contents" (the release workflow asks for what it needs itself).
   Optional and recommended once the repository is public: Settings → Environments → release → add yourself as a
   required reviewer and move the four signing secrets there, so no release is signed without your approval.

Public builds update themselves from this repository's GitHub Releases (the workflow builds them with
`UPDATE_REPO` = the repository). They check the newest non-pre-release, download `lyfra-<version>.apk`,
check it against `SHA256SUMS.txt`, and install it; Android refuses it unless it's signed with the same key.
Your own builds (made with `tools/release.sh`) leave `UPDATE_REPO` empty and update from your relay only.

## Each release

```bash
git tag v0.6.5 && git push origin v0.6.5
```

or Actions → Release → Run workflow → version `0.6.5`. A version with a suffix (`0.6.5-beta.1`) is
marked as a pre-release. On a private repository the build-provenance step is skipped (it needs a public
repository on the free plan), and a release made there becomes visible when the repository is made public:
delete test releases and tags first. The workflow refuses to publish if the release key is missing (it never ships a
debug-signed APK).

## Checking a release

```bash
sha256sum -c SHA256SUMS.txt
apksigner verify --print-certs lyfra-0.6.5.apk     # compare with the fingerprint in the release notes
gh attestation verify lyfra-0.6.5.apk -R <owner>/<repo>
```
