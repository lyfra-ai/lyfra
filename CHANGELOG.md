# Changelog

Notable changes per release. Versions follow [semantic versioning](https://semver.org/); the newest is on top.

## 0.6.7

- Bill reminders: an offer in the same notification ("Up to ₹1000 cashback") is no longer read as the bill amount.
  A reminder with no bill amount makes a task without an amount.
- The same bill announced by several apps makes one task, and a bill task closes when a payment of that amount, or
  a card-bill payment to that card, is recorded from any app or bank SMS.

## 0.6.6

- Free 2-week trial: **Try free for 2 weeks** on the walkthrough's *Your relay* step and in Settings → AI connection
  connects your phone to a trial relay, so you can try Lyfra with your AI before setting up your own relay.
- Recovery card says how HRV and resting heart rate compare in words ("14% below your usual").
- Setup no longer assumes a Fitbit: the Health Connect step names other watch and fitness apps too.
- The Screen time step says what to do when Android blocks usage access and the three-dot menu doesn't show.
- A support link in Settings.

## 0.6.5 — public beta

First public release.

- Collects your day on the phone: sleep and health (Health Connect), money from bank SMS and payment
  notifications, screen time, calendar, places, battery.
- An MCP server (the relay) lets your AI assistant read it live from the phone, with nothing stored in the cloud.
- Home-screen widget, reminders, nudges, wind-down pauses, food and gym logging through chat.
- Connect your AI through your own relay. A free 2-week trial relay is planned (its code is in `relay/src/trial`) and is not switched on in this release.
- The Today page can be arranged: move cards up or down and switch off the ones you don't use.
- Encrypted on the phone (SQLCipher, Android Keystore); encrypted backups with your own passphrase.
