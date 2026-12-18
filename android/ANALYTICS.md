# Gameplay analytics and the year in review

Two separate things, both in `web/page.html`:

1. **Firebase Analytics** (Android app, only for players whose consent allows it) tells you how the game is played across all players.
2. **The year in review** is a per-year record kept on the player's device only, for a rewind screen later. It is never sent anywhere.

## 1. What the app sends to Firebase

| Event | Parameters | Use it for |
|---|---|---|
| `puzzle_start` | `mode` (daily, archive, ladder, endless), `puzzle` (easy/medium/hard, `w1_l3`, `run_4`), `size`, `date` (archive) | How many start each mode |
| `puzzle_solve` | the above, plus `seconds`, `hints`, and `level` + `replay` (Ladder), `streak` (Daily), `run` (Endless) | Solve times, hint use, difficulty |
| `level_up` | `level` (1-150), `world` (meadow, ocean, desert, aurora, volcano, jungle, cosmos) | **How many players reach each Ladder level**. Sent once per level, the first time it is solved |
| `daily_complete` | `streak` | Players who finish all three Dailies in a day, and their streaks |
| `endless_run_end` | `run`, `best` | **Endless run lengths**. Sent when Skip ends a run |
| `tutorial_complete`, `energy_empty`, `rewarded_ad_*`, `archive_*`, `link_open` | (unchanged) | |

User properties (each player's latest value, so you can count players by it): `ladder_level` (Ladder levels solved, 0-150), `daily_streak` (current Daily streak), `endless_best` (best Endless run).

## 2. One-time setup in the Firebase console

Firebase only shows custom parameters in reports after you register them, and only from that day on (not retroactively), so do this before release.

Firebase console → your project → **Analytics → Custom definitions** (it may open Google Analytics; same place: Admin → Data display → Custom definitions).

Custom dimensions:

| Name | Scope | Parameter / property |
|---|---|---|
| Mode | Event | `mode` |
| Puzzle | Event | `puzzle` |
| Ladder level | Event | `level` |
| World | Event | `world` |
| Grid size | Event | `size` |
| Ladder level reached | User | `ladder_level` |
| Daily streak | User | `daily_streak` |
| Best Endless run | User | `endless_best` |

Custom metrics (Event scope, unit Standard): `seconds`, `hints`, `run`, `streak`.

## 3. Reports to build (Google Analytics → Explore)

- **Ladder levels reached**: Free form, rows = *Ladder level*, values = *Total users*, filter *Event name = level_up*. Each row is how many players solved that level. A Funnel exploration with steps `level_up` level 1, 10, 20, 40, 60, 80, 100, 125, 150 shows where players drop off.
- **Ladder level distribution**: Free form, rows = *Ladder level reached* (user property), values = *Total users*: where players are right now.
- **Daily**: Free form, filter *Event name = puzzle_solve* and *Mode = daily*, rows = *Puzzle* (easy/medium/hard), values = *Event count*, *Total users*, and averages of *seconds* and *hints*. Add *Date* as a column for a daily trend. `daily_complete` users = players who did all three.
- **Endless**: Free form, filter *Event name = endless_run_end*, rows = *run*, values = *Event count*; or rows = *Best Endless run* (user property), values = *Total users*.

Notes: counts include only players whose consent allows analytics (EEA/UK/Switzerland players who decline aren't counted). Google Analytics may hide rows with very few users (thresholding) while the game is small. For raw per-event data, link Firebase to BigQuery (Project settings → Integrations → BigQuery; the free sandbox is enough).

## 4. The year in review (on the device)

`zap:rewind:<year>` in localStorage, updated on every solve (Learn excluded) and on each share. `window.zzzRewind(year)` returns it (`null` for a past year with no record). Fields:

- `since`: first day covered. The first record ever also counts the Daily solves already saved that year (without hour of day); Ladder/Endless/hours count from the update on.
- `days`: days of the year (1-366) with a solve. `solves`: count by daily / archive / ladder / endless.
- `seconds`, `hints`, `clean` (solves with no hint), `fastest` (ms per grid size).
- `daily`: per difficulty `{ n, ms, best }`; `trios`: days all three were done; `bestStreak`.
- `ladderFrom` / `ladderTo`: levels solved at the start of the record and the highest since; `worlds`: worlds finished that year.
- `endless`: Endless solves; `endlessBest`: best run that year.
- `months[12]`, `weekdays[7]` (0 = Sunday), `hours[24]`: when the player plays.
- `shares`: results shared.

The data lives in the WebView's storage: it survives app updates, and uninstalling or clearing app data removes it.
