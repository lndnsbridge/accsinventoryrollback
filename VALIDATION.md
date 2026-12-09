# Release verification — 2026-11-20

Target: Minecraft Java 1.21.1 (DataVersion 3955), Fabric Loader 0.16.14, Fabric API 0.116.6+1.21.1, Java 21.0.6. Release: 1.0.2.

The build passed against the supplied playerdata fixture. Data-only tests passed 204 assertions; the same suite inside Minecraft passed 209 assertions, including native item codec and Adventure text checks. The fixture was read without modification.

All four headless GameTests passed, with locally backed-up Accessories `1.1.0-beta.53+1.21.1` and owo `0.12.15.4+1.21` installed in the isolated test runtime:

1. `dataSafety`: complete playerdata preservation, all six selective sections, unchanged unrelated data, exact custom components, unknown codecs rejected, slot/schema validation, immutable archives, reason-specific retention, checksum/missing/corrupt-file handling, atomic-write preservation, midnight/DST/catch-up decisions and configuration failure handling.
2. `lifecycleAndRestores`: real Fabric join/quit/death hooks with simulated connected server players, including a disconnect callback invoked from a non-server thread and safely handed to the server thread; no cancelled-death archive; pre-drop death inventory retained; online full and Ender restores; armor, offhand and exact XP; current health/hunger preserved; offline full patch and subsequent vanilla load; per-restore safety snapshots; simultaneous restore rejection; permissions provider grants/denial/revocation; all nonstandard inventory click categories blocked; browser-to-preview navigation; exact extraction without preview lore; no extraction into full staff inventory; online daily state differs correctly from saved disk; known offline players included in daily backups; source archives remain unchanged.

3. `lazyAccessoriesSerialization`: reproduced a real uninitialized Accessories holder lacking container data, then verified the fixed serializer initializes it and captures slot mappings and an equipped test item through the public API.
4. `missingAccessoriesPreview`: an old empty-holder snapshot opens an unavailable Accessories view without throwing; restore stays disabled and cannot open confirmation or change equipment; back navigation and archived NBT remain intact.

These are simulated-player server tests, not a visual client or a full Cobblemon-pack playtest. Trinkets, all modded equipment callbacks/client synchronization, LuckPerms-specific inheritance and rendered GUI layout remain staging checks. The optional-mod test runtime includes owo's nested Endec libraries explicitly; neither Accessories nor owo is bundled in the release.

Version 1.0.0 snapshots remain readable and immutable. Accessories items omitted by an old snapshot cannot be reconstructed from that snapshot; create a fresh backup after installing 1.0.1.

Expected error-level log entries during tests deliberately exercise corrupt snapshot handling. Network-restricted test runs can also log a failed Mojang public-key request; the isolated server tests do not authenticate clients and completed successfully.
