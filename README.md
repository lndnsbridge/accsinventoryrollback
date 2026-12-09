# ACCSInventoryRollback

ACCSInventoryRollback is a server-side Fabric mod for **Minecraft Java 1.21.1** used by ACCS, a CRAZY cobblemon server. It gives authorized staff immutable player inventory backups, historical previews, individual item recovery, and carefully limited rollback tools without requiring a client-side companion mod.

## What problem it solves

Vanilla playerdata contains far more than inventory state. Replacing an entire old player file can unintentionally roll back health, location, advancements, Cobblemon data, or fields owned by other mods. ACCSInventoryRollback stores complete backup evidence but restores only an explicit selection: vanilla inventory and exact XP, Ender Chest, Trinkets, or Accessories. Every restore creates and verifies a `PRE_RESTORE` safety snapshot first.

Backups are created for joins, disconnects, deaths, daily scheduling, manual requests, and pre-restore safety. Online player state is serialized on the Minecraft server thread, then compressed and written by a dedicated IO worker. Offline restoration uses guarded atomic file replacement and coordinates with login loading.

## Platform and requirements

- Minecraft Java Edition 1.21.1
- Java 21
- Fabric Loader 0.16.14 or newer
- Fabric API 0.116.6+1.21.1
- A dedicated Fabric server; no client installation is required for the vanilla chest GUI
- LuckPerms is optional. The included Fabric Permissions API uses `accsinventoryrollback.admin`; operator level 4 is the fallback when no permission provider is installed.
- Trinkets and Accessories are optional runtime integrations. Their installed versions must retain the supported public APIs and saved-data layouts.

Adventure/MiniMessage and the Fabric Permissions API are included in the built mod JAR. Fabric API itself remains a normal server dependency.

## Project structure

| Path | Purpose |
| --- | --- |
| `src/main/java` | Backup storage, restore validation, commands, GUI, optional inventory adapters, and lifecycle hooks |
| `src/main/resources` | Fabric metadata and the login-load coordination mixin configuration |
| `src/test/java` | Data, schema, corruption, retention, atomic-write, and schedule checks |
| `src/gametest` | Headless Minecraft lifecycle, restore, GUI, permissions, and optional Accessories regression tests |
| `config.example.json` | Documented configuration example for `config/ACCS/inventory-rollback.json` |
| `VALIDATION.md` | Release verification scope and known live-staging boundaries |
| `REFERENCE-REVIEW.md` | Data-format and clean-room reference review notes |

## Build and test

No system Gradle installation is required. Install a Java 21 JDK, clone the repository, and use the included Gradle wrapper.

PowerShell or Command Prompt:

```powershell
.\gradlew.bat build
.\gradlew.bat runGameTest
```

Linux or macOS:

```bash
./gradlew build
./gradlew runGameTest
```

`build` compiles the mod and runs the data safety suite. `runGameTest` starts an isolated headless Minecraft test server; it does not contact or modify a production server. The remapped runtime JAR is written to `build/libs/ACCSInventoryRollback <version>.jar`. Source and test JARs are not server mods.

For an optional read-only regression check against a local Minecraft playerdata file:

```powershell
.\gradlew.bat build runGameTest '-PplayerFixture=C:\path\player-uuid.dat'
```

Local Accessories integration tests can additionally receive a directory containing the matching Accessories and owo-lib JARs with `-PaccessoriesTestDir=C:\path\to\mods`. Those third-party JARs are never bundled into this project.

## Installation and use

1. Build the project or obtain its remapped runtime JAR.
2. Place `ACCSInventoryRollback <version>.jar` in the Fabric server's `mods` directory alongside Fabric API.
3. Start the server. The mod creates `config/ACCS/inventory-rollback.json` if it does not exist.
4. Grant trusted staff `accsinventoryrollback.admin` through the installed Fabric-compatible permission provider.
5. Open the staff browser with `/accsir <player>`, or use `/accsir <player> backup` for a manual snapshot.

Snapshots are stored below the active world's `ACCS/inventory-rollback/<uuid>/` directory. The configuration controls retention by backup reason, the branded MiniMessage prefix, and player-facing messages. Invalid configuration disables the feature instead of replacing working production settings.

## Currently implemented

- Immutable, checksummed full-playerdata backup archives
- JOIN, QUIT, DEATH, DAILY, MANUAL, and PRE_RESTORE triggers
- Los Angeles calendar-day scheduling with DST-safe catch-up behavior
- Online and offline player support with login-race coordination
- Selective vanilla inventory, exact XP, Ender Chest, Trinkets, and Accessories restore paths
- Safety snapshots, confirmation tokens, concurrent-operation rejection, and audit logging
- Vanilla server inventory GUI with pagination, historical previews, exact item extraction, and movement/exploit prevention
- Configurable Adventure/MiniMessage branding and notifications
- Preservation of unrelated Cobblemon and other mod-owned playerdata during selective restoration

## Planned functionality

Pokémon party or PC restoration is **not implemented or released**. A future integration would use the installed Cobblemon storage API through a separate adapter, with its own validation, safety snapshots, and confirmation flow. It will not be added to the existing full-inventory restore allowlist or implemented by deserializing an archived whole player.

Rendered GUI inspection with a real client, every modpack-specific equipment callback, LuckPerms inheritance, and full Cobblemon coexistence remain staging checks for the exact production modpack; automated tests do not claim that those live checks have occurred.
