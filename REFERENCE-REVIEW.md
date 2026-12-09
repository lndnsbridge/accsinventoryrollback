# Reference review

The supplied playerdata was inspected read-only. Its DataVersion is 3955 (Minecraft 1.21.1). It contains `Inventory`, `EnderItems`, the three XP fields, `fabric:attachments`, `cardinal_components`, and unrelated Cobblemon/mod data. Its example paper item stores `minecraft:custom_model_data` in the modern item `components` compound. No player file is embedded in the release.

Trinkets data uses `cardinal_components/trinkets:trinkets`, group/slot names, positional `Items`, and a separate `Metadata` compound. Accessories uses `fabric:attachments/accessories:inventory_holder/accessories_containers`, named containers, sizes and sparse item/cosmetic lists. Public Accessories 1.21.x source confirms its sparse lists use integer `Slot`, not vanilla inventory's byte `Slot`.

InventoryRollbackPlus event, data, click-handler and restoration sources were read to understand behaviors. No source or translated implementation was copied into this Fabric mod. In particular, broad health/food restoration and recalculated XP behavior from the reference are not used; the requested selective fields and exact stored XP are authoritative.

Public API references consulted:

- Fabric death events: https://maven.fabricmc.net/docs/fabric-api-0.115.6+1.21.1/net/fabricmc/fabric/api/entity/event/v1/ServerLivingEntityEvents.html
- Permissions API: https://github.com/lucko/fabric-permissions-api/blob/master/USAGE.md
- Trinkets API: https://github.com/emilyploszaj/trinkets/tree/main/src/main/java/dev/emi/trinkets/api
- Accessories 1.21.x API and inventory serialization: https://github.com/wisp-forest/accessories/tree/1.21.x/common/src/main/java/io/wispforest/accessories
- Fabric testing: https://github.com/FabricMC/fabric-docs/blob/main/versions/1.21.1/develop/automatic-testing.md
