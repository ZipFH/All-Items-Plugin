# AllItemsChallenge (Paper 26.3)

An "All Items" challenge plugin for Minecraft Java **26.3** on **Paper**. Players collect every obtainable item, one target at a time, in a random order, with a boss bar, timer, item browser and saved progress.

The feature set follows the popular All Items plugins for 1.19 to 26.2 (AllItemsMini, AllItems Challenge, All the Items), rebuilt on the current Paper API.

## Features

- **Item list read from the server at startup.** New 26.3 items are included automatically. Items locked behind a disabled experimental datapack are left out.
- **Unobtainable items filtered out:** spawn eggs, infested blocks, command and structure blocks, bedrock, spawners, trial spawners, vaults, test blocks and similar. You can add your own exclusions with `*` patterns, or force items back in.
- **Item variants count separately:** every potion, splash potion, lingering potion and tipped arrow type, every goat horn, every enchanted book enchantment, every suspicious stew effect and every ominous bottle level is its own item. Each group can be switched off under `items.variants` in `config.yml`.
- **Item picture in the boss bar:** the current item's texture is shown in front of its name (needs Minecraft 1.21.9+ on the player's side, no resource pack). Items the game draws in 3D, like chests, beds, banners and heads, show only their name. The texture list in `src/main/resources/sprites.properties` is generated with `python tools/generate_sprites.py <client jar>`; run it again after a Minecraft update.
- **Full names:** music discs, armor trim templates and banner patterns are shown with their song or pattern, e.g. "Music Disc (C418 - cat)".
- **Two modes:**
  - `shared`: the whole server works on one target together.
  - `individual`: every player has their own queue and boss bar, and the same seed gives everyone the same order.
- **Automatic detection.** An item counts as soon as it is in someone's inventory, whether from pickup, crafting, chest, trade or anything else. If the next target is already in an inventory, it counts straight away too. Optionally, one of the item is consumed when it counts.
- **Boss bar** showing the current item and progress, plus an **action-bar timer**. The timer pauses on its own when the server is empty.
- **Item browser** (`/allitems list`): pages of missing and collected items, with who found each one and at what challenge time.
- **Queue preview, skip, pause and resume, and reset with a chosen seed.**
- **Messages in English and German** (MiniMessage format). Copy a language file to add more.
- **Progress saved** in `data.yml`. It survives restarts, and after a Minecraft update the saved queue picks up new items.

## Commands

| Command | Description | Permission |
|---|---|---|
| `/allitems` or `/allitems info [player]` | Progress, current item, time | `allitems.use` |
| `/allitems next [player]` | Upcoming items | `allitems.use` |
| `/allitems list [missing\|collected] [player]` | Item browser menu | `allitems.use` |
| `/allitems seed` | Show the seed | `allitems.use` |
| `/allitems start` | Start, or continue a paused challenge | `allitems.admin` |
| `/allitems pause` / `resume` | Pause or resume the challenge and timer | `allitems.admin` |
| `/allitems skip [player]` | Skip the current item | `allitems.admin` |
| `/allitems reset [seed]` | New random order, timer back to 0 | `allitems.admin` |
| `/allitems mode <shared\|individual>` | Switch mode (resets progress) | `allitems.admin` |
| `/allitems reload` | Reload config, language and item pool | `allitems.admin` |

The aliases `/ai` and `/aic` also work. `allitems.use` is given to everyone by default, and `allitems.admin` to ops.

## Build

You need JDK 25. If no JDK 25 is installed, Gradle downloads one automatically.

```bash
./gradlew build
```

The plugin jar is written to `build/libs/AllItemsChallenge-1.0.0.jar`.

**Building without a local setup:** push this folder to a GitHub repository. The included workflow (`.github/workflows/build.yml`) builds the jar and attaches it to each run as a downloadable artifact.

To build against a newer Paper 26.3 API build, change `paperApiVersion` in `gradle.properties`.

## Install

1. Run Paper 26.3 on Java 25.
2. Put the jar in `plugins/` and restart the server.
3. Optionally edit `plugins/AllItemsChallenge/config.yml`, then run `/allitems reload`.
4. Run `/allitems start`.

## Notes

- Commands use Paper's command API (`registerCommand`), because YAML-declared Bukkit commands are marked obsolete as of Paper 26.3.
- The plugin uses only the Paper API and no server internals, so Minecraft hotfixes such as 26.3.x shouldn't need code changes.
- Spigot and Folia are not supported.
