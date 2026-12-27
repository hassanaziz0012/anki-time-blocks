# Anki Time Blocks

An Android app that turns today's Anki cards into short blocks spread over your day, and
notifies you when each one starts. You don't decide when to study: the notification comes, you review
until the timer ends.

- Counts today's reviews and new cards from [AnkiDroid](https://github.com/ankidroid/Anki-Android).
- Works out the minutes from your own speed, which it learns from finished blocks.
- Plans blocks between the hours you choose, around quiet times, to finish as early as you like
  (Relaxed, Steady or Fast).
- Adapts to you: learns the block length (5 to 30 minutes) and the times of day that work for you, and plans
  fewer, longer blocks if you miss many. The next block always keeps its time when a block ends on schedule.
- Checks your cards during a block and suggests finishing early or adding a few minutes. One tap accepts it.
- Missed a block? It reminds you once, then moves the cards into the rest of the day.
- Pause a block from its notification or the app. After 20 minutes the block ends and the cards left are planned again.
- Start opens AnkiDroid with a countdown in the notification shade and, on Android 16 and up, the status bar.
- Updates itself from this repo's releases.

## Install

Get the APK from [Releases](https://github.com/hassanaziz0012/anki-time-blocks/releases) on a phone with
Android 13 or newer and AnkiDroid. Later versions install themselves.

## Reviews done on a computer

AnkiWeb has no public API, so the app sees what AnkiDroid sees. Starting a block opens
AnkiDroid at its deck list, where it syncs by itself if **Automatic synchronization** is on in its
settings and the last sync was over ten minutes ago. That brings in reviews from a computer, once the
computer has synced too. The sync button on the Today screen does the same at any time.

## Build

```bash
./gradlew testDebugUnitTest assembleDebug
scripts/screenshots.sh     # a PNG of every screen, no phone needed
scripts/release.sh --help
```

The typeface is [Google Sans Flex](https://github.com/google/fonts/tree/main/ofl/googlesansflex), under
the SIL Open Font License.
