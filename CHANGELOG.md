# Changelog

Notable changes per release. Versions follow [semantic versioning](https://semver.org/); the newest is on top.

## 0.6.5 — public beta

First public release.

- Collects your day on the phone: sleep and health (Health Connect), money from bank SMS and payment
  notifications, screen time, calendar, places, battery.
- An MCP server (the relay) lets your AI assistant read it live from the phone, with nothing stored in the cloud.
- Home-screen widget, reminders, nudges, wind-down pauses, food and gym logging through chat.
- Connect your AI through your own relay. A free 2-week trial relay is planned (its code is in `relay/src/trial`) and is not switched on in this release.
- The Today page can be arranged: move cards up or down and switch off the ones you don't use.
- Encrypted on the phone (SQLCipher, Android Keystore); encrypted backups with your own passphrase.
