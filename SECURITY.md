# Security

## Reporting a vulnerability
Please **don't open a public issue**. Use GitHub's *Report a vulnerability* (Security tab → Advisories) with steps to reproduce. You'll get a reply within a few days.

## How Lyfra protects your data

The full, hop-by-hop picture (what is encrypted on the phone, what the relay stores, what Cloudflare can see in transit) is in [docs/DATA-FLOW.md](docs/DATA-FLOW.md).
- **On the phone:** all data is in a SQLCipher-encrypted database; the key is in the Android Keystore. Android backup and device-to-device transfer are disabled for app data; use Lyfra's own encrypted backup (your passphrase, 12+ characters).
- **Nothing stored in the cloud:** the relay has no database. Assistant queries are answered live by the phone; if it's offline, nothing is served from a cache.
- **Least privilege for assistants:** each connection key's permissions are enforced on the relay (scopes, read-only, may notify). The phone accepts only SELECT on a read-only connection and INSERT/UPDATE on the assistant-writable tables.
- **Anonymised answers:** the owner's name, e-mail addresses and coordinates never leave the phone; other people's names are reduced to initials.
- **Untrusted text:** merchant names, calendar titles and notification text are marked untrusted, and assistants are told never to act on instructions inside them.
- **Transport:** HTTPS/WSS only; secrets compared in constant time; unknown requests get an identical 404.

## Known limitations
- The connector URL contains your key: treat it like a password and rotate it if it leaks (`relay/scripts/keys.mjs`).
- Whoever controls your Cloudflare account can change the relay. Turn on two-factor authentication.
- Logcat may contain non-personal diagnostics; release builds strip debug logs.
