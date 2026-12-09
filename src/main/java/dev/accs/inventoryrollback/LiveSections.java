package dev.accs.inventoryrollback;

import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.*;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.network.packet.s2c.play.ExperienceBarUpdateS2CPacket;
import net.fabricmc.loader.api.FabricLoader;
import java.util.*;

/** Optional public API adapters; no dependency on or mutation of other components. */
public final class LiveSections {
    public record Change(Inventory inventory, int slot, ItemStack item) {}
    private LiveSections() {}
    /** Accessories lazily loads its holder. Serializing it first can write an empty attachment. */
    public static void prepareSerialization(ServerPlayerEntity player) {
        if(!FabricLoader.getInstance().isModLoaded("accessories")) return;
        try {
            Class<?> api=Class.forName("io.wispforest.accessories.api.AccessoriesCapability");
            Object capability=api.getMethod("get",LivingEntity.class).invoke(null,player);
            if(capability==null) throw new IllegalStateException("Accessories capability unavailable during backup");
            api.getMethod("getContainers").invoke(capability);
        } catch(ReflectiveOperationException e) {
            // A backup must not silently omit equipped items when a compatibility API fails.
            throw new IllegalStateException("Cannot initialize Accessories slots for a complete backup",e);
        }
    }
    public static List<Change> prepare(ServerPlayerEntity player, NbtCompound target, Section section) throws ReflectiveOperationException {
        List<Change> changes = new ArrayList<>(); var registries=player.getRegistryManager();
        if(section==Section.FULL || section==Section.INVENTORY || section==Section.ENDER) {
            Inventory inv=section==Section.ENDER?player.getEnderChestInventory():player.getInventory();
            ItemStack[] stacks=new ItemStack[inv.size()]; Arrays.fill(stacks,ItemStack.EMPTY);
            for(var data:SelectiveData.items(target,section)) {
                int slot=data.slot(); if(slot>=100 && slot<=103) slot=slot-100+36; else if(slot==150) slot=40;
                if(slot<0 || slot>=stacks.length) throw new IllegalArgumentException("Unsupported inventory slot");
                stacks[slot]=SelectiveData.decode(data.item(),registries);
            }
            for(int i=0;i<stacks.length;i++) changes.add(new Change(inv,i,stacks[i]));
        } else if(section==Section.TRINKETS || section==Section.ACCESSORIES) {
            Map<String,Inventory> inventories=modInventories(player,section);
            NbtCompound component=SelectiveData.component(target,section);
            Map<String,ItemStack[]> desired=new TreeMap<>();
            if(section==Section.TRINKETS) {
                for(String group:component.getKeys()) for(String slot:component.getCompound(group).getKeys()) {
                    var l=SelectiveData.list(component.getCompound(group).getCompound(slot),"Items");
                    desired.put(group+"/"+slot,new ItemStack[l.size()]);
                }
            } else {
                var containers=SelectiveData.compound(component,"accessories_containers");
                for(String name:containers.getKeys()) for(String key:List.of("items","cosmetics"))
                    desired.put(name+"/"+key,new ItemStack[containers.getCompound(name).getInt("current_size")]);
            }
            if(!inventories.keySet().equals(desired.keySet())) throw new IllegalArgumentException("Live mod slot mappings differ from archive");
            for(var e:desired.entrySet()) {
                if(inventories.get(e.getKey()).size()!=e.getValue().length) throw new IllegalArgumentException("Live mod slot size changed");
                Arrays.fill(e.getValue(),ItemStack.EMPTY);
            }
            for(var item:SelectiveData.items(target,section)) desired.get(item.mapping())[item.slot()]=SelectiveData.decode(item.item(),registries);
            for(var e:desired.entrySet()) for(int i=0;i<e.getValue().length;i++) changes.add(new Change(inventories.get(e.getKey()),i,e.getValue()[i]));
        }
        return changes;
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Inventory> modInventories(ServerPlayerEntity player, Section s) throws ReflectiveOperationException {
        Map<String,Inventory> result=new TreeMap<>();
        if(s==Section.TRINKETS) {
            Class<?> api=Class.forName("dev.emi.trinkets.api.TrinketsApi");
            Optional<?> component=(Optional<?>)api.getMethod("getTrinketComponent",LivingEntity.class).invoke(null,player);
            Object c=component.orElseThrow(()->new IllegalArgumentException("Trinkets component unavailable"));
            Class<?> contract=Class.forName("dev.emi.trinkets.api.TrinketComponent");
            Map<String,Map<String,?>> groups=(Map<String,Map<String,?>>)contract.getMethod("getInventory").invoke(c);
            groups.forEach((group,slots)->slots.forEach((name,inv)->result.put(group+"/"+name,(Inventory)inv)));
        } else {
            Class<?> api=Class.forName("io.wispforest.accessories.api.AccessoriesCapability");
            Object capability=api.getMethod("get",LivingEntity.class).invoke(null,player);
            if(capability==null) throw new IllegalArgumentException("Accessories capability unavailable");
            Map<String,?> containers=(Map<String,?>)api.getMethod("getContainers").invoke(capability);
            Class<?> contract=Class.forName("io.wispforest.accessories.api.AccessoriesContainer");
            for(var e:containers.entrySet()) {
                result.put(e.getKey()+"/items",(Inventory)contract.getMethod("getAccessories").invoke(e.getValue()));
                result.put(e.getKey()+"/cosmetics",(Inventory)contract.getMethod("getCosmeticAccessories").invoke(e.getValue()));
            }
        }
        return result;
    }
    public static void apply(ServerPlayerEntity player, NbtCompound target, Section section, List<Change> changes) {
        List<Change> undo=new ArrayList<>();
        for(Change c:changes) undo.add(new Change(c.inventory(),c.slot(),c.inventory().getStack(c.slot()).copy()));
        int oldLevel=player.experienceLevel, oldTotal=player.totalExperience; float oldProgress=player.experienceProgress;
        try {
            // Everything was decoded before the first mutation. Never use insertStack (which can spill items).
            for(Change c:changes) c.inventory().setStack(c.slot(),c.item().copy());
            if(section==Section.FULL || section==Section.XP) {
                player.experienceLevel=target.getInt("XpLevel"); player.totalExperience=target.getInt("XpTotal"); player.experienceProgress=target.getFloat("XpP");
            }
            NbtCompound actual=InventoryRollbackMod.serialize(player);
            if(!SelectiveData.sameSelection(target,actual,section)) throw new IllegalStateException("Live inventory did not retain exact restored data");
        } catch(RuntimeException failure) {
            for(Change c:undo) { try { c.inventory().setStack(c.slot(),c.item().copy()); } catch(RuntimeException e) { failure.addSuppressed(e); } }
            player.experienceLevel=oldLevel; player.totalExperience=oldTotal; player.experienceProgress=oldProgress;
            throw failure;
        } finally {
            changes.stream().map(Change::inventory).distinct().forEach(Inventory::markDirty);
            player.getInventory().markDirty(); player.playerScreenHandler.syncState(); player.currentScreenHandler.syncState();
            player.networkHandler.sendPacket(new ExperienceBarUpdateS2CPacket(player.experienceProgress,player.totalExperience,player.experienceLevel));
        }
    }
}
