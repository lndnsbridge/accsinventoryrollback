package dev.accs.inventoryrollback.mixin;

import dev.accs.inventoryrollback.InventoryRollbackMod;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.nbt.NbtCompound;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.Optional;

@Mixin(PlayerManager.class)
public abstract class PlayerManagerMixin {
    @Inject(method="loadPlayerData", at=@At("HEAD"))
    private void accsir$awaitOfflineWrite(ServerPlayerEntity player, CallbackInfoReturnable<Optional<NbtCompound>> ci) {
        InventoryRollbackMod.awaitOffline(player.getUuid());
    }
}
