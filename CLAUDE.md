# Anki Time Blocks

Plans Anki reviews as time blocks (Kotlin, Compose, Material 3 Expressive). README.md says what it does.

## Commands
- Gradle only through the lock shared by every app on this machine: `flock ~/.cache/phantom-android-gradle.lock ./gradlew testDebugUnitTest assembleDebug`. No emulator.
- `scripts/screenshots.sh` renders every screen on made-up data. Look at the PNGs after a UI change.
- `scripts/release.sh --publish --bump patch --notes "..."` ships: every phone installs it by itself within hours. The signing key is `~/.config/anki-time-blocks/release.keystore`, named in `keystore.properties`; an APK signed with another key can't update the app.
- The debug app is `me.hassandev.ankitimeblocks.debug`, installs beside the real one and never updates itself.

## Map (`app/src/main/java/me/hassandev/ankitimeblocks`)
- `plan/Planner.kt`: cards to minutes to block times. Pure.
- `plan/Habits.kt`: what past blocks say about the user (length, best hours, misses) and the offers during a block. Pure.
- `plan/Engine.kt`: runs the day. Everything hangs off `tick()`, which is safe to call late or twice, and sets one alarm for the next event. `EngineTest` runs whole days on a fake clock; add a case there for any rule change.
- `anki/AnkiDroid.kt`: reads counts through AnkiDroid's content provider. Never write to the collection.
- `system/`: alarm, notifications, state file. `StartActivity` starts a block and opens AnkiDroid so that it syncs.
- `update/`: GitHub releases and the installer.
- `ui/`: one file per screen.

## Rules
- `AppState` is saved as JSON on the phone: give new fields defaults, and don't rename or remove old ones.
- The next block the user can see must not move unless they changed something, missed or skipped one, or it clashes. Later ones may be refitted when a block ends, never just because the app was opened.
- UI follows the m3-expressive skill: theme colours, type and motion only.
- Public repo: no keys, emails or card content.
- Commits, PRs and files carry no attribution lines or model names.
