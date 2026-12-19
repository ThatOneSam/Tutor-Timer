# Tutor Timer

Version: 2.0.0

[![Build](https://github.com/ThatOneSam/Tutor-Timer/actions/workflows/build.yml/badge.svg)](https://github.com/ThatOneSam/Tutor-Timer/actions/workflows/build.yml)

A [RuneLite](https://runelite.net/) plugin that tracks the 30-minute cooldown for
claiming free runes and arrows from Captain Harlan in Lumbridge.

---

## How It Works

Captain Harlan replaced the separate combat tutors on 3 November 2026. You can
find him next to the Lumbridge general store. Every 30 minutes he gives you one of:

- **Runes**: 40 air runes and 40 mind runes, plus a staff if you have none
- **Arrows**: 40 bronze arrows, plus a shortbow if you have none
- **Sword and shield**

All of them share one cooldown, so there is one info box. The plugin listens for
the claim and starts the countdown. The first time you claim a set, Captain Harlan
may give it to you while you are still waiting. The countdown then starts again.

**Quest needed:** Captain Harlan has no claim option until you progress through
*Mudfoot's Big Adventure*.

### Timer States

- **?** – No claim seen yet. Claim once to start tracking.
- **12:34** – Time remaining until you can claim again. The game counts whole
  minutes, so a new timer starts between 30 and 31 minutes.
- **Ready!** – Go grab your free stuff!

> _Note:_ if you ask too early, Captain Harlan says how many minutes are left. The plugin uses that to start or correct the timer.

---

## Settings

- **Show info box**: master switch for displaying the info box
- **Show info box only when ready**: hide the info box until the timer shows **Ready!**
- **Notify when ready**: send a notification when the cooldown expires
- **Show seconds**: toggle seconds in the countdown display

---

## License

See [LICENSE](LICENSE) for details.
