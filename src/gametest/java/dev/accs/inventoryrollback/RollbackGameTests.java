package dev.accs.inventoryrollback;

import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.test.*;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.nbt.*;
import net.minecraft.item.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.CustomModelDataComponent;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.world.GameMode;
import java.util.*;
import java.util.concurrent.*;

/** Runs inside Minecraft, with Fabric transformations, real registries and simulated server players. */
public final class RollbackGameTests implements FabricGameTest {
    @GameTest(templateName=EMPTY_STRUCTURE,tickLimit=200)
    public void missingAccessoriesPreview(TestContext context) throws Exception {
        var m=InventoryRollbackMod.instance;
        var staff=context.createMockCreativeServerPlayerInWorld();
        me.lucko.fabric.api.permissions.v0.PermissionCheckEvent.EVENT.register((who,node)->
            who instanceof net.minecraft.server.command.ServerCommandSource command && command.getEntity()==staff && node.equals(InventoryRollbackMod.PERMISSION)
                ?net.fabricmc.fabric.api.util.TriState.TRUE:net.fabricmc.fabric.api.util.TriState.DEFAULT);
        NbtCompound empty=InventoryRollbackMod.serialize(staff);
        if(!empty.contains("fabric:attachments",NbtElement.COMPOUND_TYPE))empty.put("fabric:attachments",new NbtCompound());
        empty.getCompound("fabric:attachments").put(SelectiveData.ACCESSORIES,new NbtCompound());
        var snapshot=new SnapshotStore.Snapshot("historical",staff.getUuid(),"Staff",java.time.Instant.now(),Reason.JOIN,"",empty);
        var preview=RollbackGui.class.getDeclaredMethod("preview",ServerPlayerEntity.class,java.util.UUID.class,SnapshotStore.Snapshot.class,Section.class,int.class,int.class);
        preview.setAccessible(true);preview.invoke(m.gui,staff,staff.getUuid(),snapshot,Section.ACCESSORIES,0,0);
        var screen=staff.currentScreenHandler;
        context.assertTrue(screen instanceof LockedScreen && screen.getSlot(49).getStack().isOf(Items.BARRIER),"Missing historical Accessories layout opens a read-only unavailable view");
        screen.onSlotClick(49,0,SlotActionType.PICKUP,staff);
        context.assertTrue(staff.currentScreenHandler==screen && !m.restoring.contains(staff.getUuid()),"Unavailable restore cannot open confirmation or modify equipment");
        screen.onSlotClick(50,0,SlotActionType.PICKUP,staff);
        context.assertTrue(staff.currentScreenHandler!=screen,"Back navigation remains usable for old empty-holder backups");
        context.assertTrue(snapshot.player().equals(empty),"Unavailable preview leaves historical NBT unchanged");
        staff.closeHandledScreen();m.server.getPlayerManager().remove(staff);context.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE,tickLimit=200)
    public void lazyAccessoriesSerialization(TestContext context) throws Exception {
        if(!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("accessories")){context.complete();return;}
        var m=InventoryRollbackMod.instance;
        var player=new ServerPlayerEntity(m.server,context.getWorld(),new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"LazyAccessories"),net.minecraft.network.packet.c2s.common.SyncedClientOptions.createDefault());
        NbtCompound raw=new NbtCompound();player.writeNbt(raw);
        context.assertTrue(SelectiveData.accessoriesPreviewIssue(raw).isPresent(),"Uninitialized real Accessories holder reproduces the missing-container state");
        NbtCompound snapshot=InventoryRollbackMod.serialize(player);
        context.assertTrue(SelectiveData.accessoriesPreviewIssue(snapshot).isEmpty(),"Backup initializes real Accessories slot mappings before serialization");
        var changes=LiveSections.prepare(player,snapshot,Section.ACCESSORIES);
        context.assertFalse(changes.isEmpty(),"Real public Accessories API exposes initialized live slots");
        var slot=changes.getFirst();slot.inventory().setStack(slot.slot(),new ItemStack(Items.PAPER));
        NbtCompound occupied=InventoryRollbackMod.serialize(player);
        context.assertTrue(SelectiveData.items(occupied,Section.ACCESSORIES).stream().anyMatch(i->i.item().getString("id").equals("minecraft:paper")),"New snapshot retains occupied real Accessories slots");
        context.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE,tickLimit=400)
    public void dataSafety(TestContext context) throws Exception {
        String fixture=System.getProperty("accsir.fixture");
        RollbackTest.main(fixture==null?new String[0]:new String[]{fixture});
        context.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE,tickLimit=1200)
    public void lifecycleAndRestores(TestContext context) {
        InventoryRollbackMod m=InventoryRollbackMod.instance;
        ServerPlayerEntity p=context.createMockCreativeServerPlayerInWorld();
        p.changeGameMode(GameMode.SURVIVAL);
        var staff=context.createMockCreativeServerPlayerInWorld();
        var grant=new java.util.concurrent.atomic.AtomicBoolean(true);
        var id=p.getUuid();var source=m.server.getCommandSource();
        ItemStack original=new ItemStack(Items.PAPER);original.set(DataComponentTypes.CUSTOM_MODEL_DATA,new CustomModelDataComponent(357));
        p.getInventory().setStack(0,original.copy());p.getInventory().setStack(36,new ItemStack(Items.IRON_BOOTS));p.getInventory().setStack(40,new ItemStack(Items.SHIELD));
        p.getEnderChestInventory().setStack(2,new ItemStack(Items.DIAMOND));p.experienceLevel=14;p.totalExperience=234;p.experienceProgress=0.35f;
        NbtCompound archived=InventoryRollbackMod.serialize(p);
        int[] stage={0};long[] ticks={0};
        @SuppressWarnings("unchecked") CompletableFuture<Object>[] future=new CompletableFuture[]{null};
        String[] snapshotId={null};NbtCompound[] beforeOffline={null};
        context.runAtEveryTick(()-> {
            ticks[0]++;
            try {
                switch(stage[0]) {
                    case 0 -> {
                        context.assertFalse(InventoryRollbackMod.allowed(staff),"Non-operator cannot access admin GUI");
                        context.assertTrue(InventoryRollbackMod.allowed(source),"Console can use administration commands");
                        // Check every click category against locked display and real player inventory.
                        SimpleInventory display=new SimpleInventory(54);display.setStack(0,new ItemStack(Items.DIAMOND));
                        int[] clicks={0};LockedScreen screen=new LockedScreen(1,staff.getInventory(),display,s->clicks[0]++);
                        for(var action:SlotActionType.values()) {screen.onSlotClick(0,0,action,staff);screen.onSlotClick(54,0,action,staff);}
                        context.assertTrue(clicks[0]==0 && display.getStack(0).isOf(Items.DIAMOND),"Revoked/missing permission blocks all clicks");
                        me.lucko.fabric.api.permissions.v0.PermissionCheckEvent.EVENT.register((who,node)->
                            who instanceof net.minecraft.server.command.ServerCommandSource command && command.getEntity()==staff && node.equals(InventoryRollbackMod.PERMISSION)?net.fabricmc.fabric.api.util.TriState.of(grant.get()):net.fabricmc.fabric.api.util.TriState.DEFAULT);
                        context.assertTrue(InventoryRollbackMod.allowed(staff),"Permissions API provider grants the exact admin node");
                        var locked=new LockedScreen(2,staff.getInventory(),display,s->clicks[0]++);staff.currentScreenHandler=locked;
                        for(var action:SlotActionType.values())if(action!=SlotActionType.PICKUP){locked.onSlotClick(0,0,action,staff);locked.onSlotClick(54,0,action,staff);}
                        context.assertTrue(clicks[0]==0 && display.getStack(0).isOf(Items.DIAMOND) && locked.getCursorStack().isEmpty(),"Shift/hotbar/drag/throw/clone/double click cannot move GUI controls");
                        locked.onSlotClick(0,0,SlotActionType.PICKUP,staff);context.assertTrue(clicks[0]==1 && display.getStack(0).isOf(Items.DIAMOND),"Normal click dispatches action without taking display item");
                        staff.closeHandledScreen();
                        future[0]=CompletableFuture.supplyAsync(()-> {try{return m.store.save(id,"MockPlayer",Reason.MANUAL,archived,"");}catch(Exception e){throw new CompletionException(e);}},m.io);
                        stage[0]++;
                    }
                    case 1 -> {
                        if(!future[0].isDone())return;
                        snapshotId[0]=((SnapshotStore.Snapshot)future[0].join()).id();
                        p.getInventory().clear();p.getInventory().setStack(3,new ItemStack(Items.STONE));p.experienceLevel=1;p.totalExperience=3;p.experienceProgress=0.1f;
                        p.setHealth(17);p.getHungerManager().setFoodLevel(13);
                        m.restore(source,id,snapshotId[0],Section.FULL);
                        m.restore(source,id,snapshotId[0],Section.FULL); // Second simultaneous request must be rejected.
                        stage[0]++;
                    }
                    case 2 -> {
                        if(m.restoring.contains(id))return;
                        context.assertTrue(ItemStack.areEqual(original,p.getInventory().getStack(0)),"Online full restore retains exact custom components");
                        context.assertTrue(p.getInventory().getStack(36).isOf(Items.IRON_BOOTS) && p.getInventory().getStack(40).isOf(Items.SHIELD),"Online armor and offhand restored");
                        context.assertTrue(p.experienceLevel==14 && p.totalExperience==234 && p.experienceProgress==0.35f,"Online XP restored exactly");
                        context.assertTrue(p.getHealth()==17 && p.getHungerManager().getFoodLevel()==13,"Online health and hunger untouched");
                        context.assertTrue(p.getEnderChestInventory().getStack(2).isOf(Items.DIAMOND),"Full restore excludes Ender Chest");
                        p.getEnderChestInventory().clear();m.restore(source,id,snapshotId[0],Section.ENDER);stage[0]++;
                    }
                    case 3 -> {
                        if(m.restoring.contains(id))return;
                        context.assertTrue(p.getEnderChestInventory().getStack(2).isOf(Items.DIAMOND),"Separate Ender Chest live restore");
                        // A cancelled death candidate must not be persisted, even when captured.
                        ServerLivingEntityEvents.ALLOW_DEATH.invoker().allowDeath(p,p.getDamageSources().generic(),100);
                        future[0]=CompletableFuture.supplyAsync(()-> {try{return m.store.list(id).stream().filter(s->s.reason()==Reason.DEATH).count();}catch(Exception e){throw new CompletionException(e);}},m.io);
                        stage[0]++;
                    }
                    case 4 -> {
                        if(!future[0].isDone())return;
                        context.assertTrue((Long)future[0].join()==0,"Cancelled death creates no DEATH snapshot");
                        p.damage(p.getDamageSources().genericKill(),Float.MAX_VALUE);
                        future[0]=CompletableFuture.supplyAsync(()-> {try{return m.store.list(id);}catch(Exception e){throw new CompletionException(e);}},m.io);stage[0]++;
                    }
                    case 5 -> {
                        if(!future[0].isDone())return;
                        @SuppressWarnings("unchecked") var backups=(List<SnapshotStore.Snapshot>)future[0].join();
                        var death=backups.stream().filter(s->s.reason()==Reason.DEATH).findFirst().orElseThrow(()->new AssertionError("Missing real death snapshot"));
                        context.assertTrue(!SelectiveData.items(death.player(),Section.FULL).isEmpty(),"Real death saves inventory before clearing/drops");
                        context.assertTrue(backups.stream().anyMatch(s->s.reason()==Reason.JOIN),"Actual connection creates JOIN snapshot");
                        // Fabric can invoke disconnect from Netty. The callback must hand serialization to the server thread.
                        CompletableFuture.runAsync(()->ServerPlayConnectionEvents.DISCONNECT.invoker().onPlayDisconnect(p.networkHandler,m.server)).join();
                        m.server.getPlayerManager().remove(p);
                        future[0]=CompletableFuture.supplyAsync(()-> {try{return SnapshotStore.readPlayer(m.playerDir.resolve(id+".dat"));}catch(Exception e){throw new CompletionException(e);}},m.io);stage[0]++;
                    }
                    case 6 -> {
                        if(!future[0].isDone())return;
                        beforeOffline[0]=(NbtCompound)future[0].join();
                        m.restore(source,id,snapshotId[0],Section.FULL);stage[0]++;
                    }
                    case 7 -> {
                        if(m.restoring.contains(id))return;
                        future[0]=CompletableFuture.supplyAsync(()-> {try{return SnapshotStore.readPlayer(m.playerDir.resolve(id+".dat"));}catch(Exception e){throw new CompletionException(e);}},m.io);stage[0]++;
                    }
                    case 8 -> {
                        if(!future[0].isDone())return;
                        var after=(NbtCompound)future[0].join();
                        context.assertTrue(SelectiveData.sameSelection(archived,after,Section.FULL),"Offline full restore persisted exact selected fields");
                        var expected=SelectiveData.patch(beforeOffline[0],archived,Section.FULL);context.assertTrue(after.equals(expected),"Offline patch preserves all unrelated current data");
                        // Exercise PlayerManager's transformed login load path against the patched file.
                        var reloaded=m.server.getPlayerManager().loadPlayerData(p).orElseThrow();
                        context.assertTrue(SelectiveData.sameSelection(archived,reloaded,Section.FULL),"Subsequent login loads the restored offline inventory");
                        future[0]=CompletableFuture.supplyAsync(()-> {try{return m.store.list(id);}catch(Exception e){throw new CompletionException(e);}},m.io);stage[0]++;
                    }
                    case 9 -> {
                        if(!future[0].isDone())return;
                        @SuppressWarnings("unchecked") var backups=(List<SnapshotStore.Snapshot>)future[0].join();
                        context.assertTrue(backups.stream().filter(s->s.reason()==Reason.PRE_RESTORE).count()==3,"Every applied restore has a safety snapshot; concurrent duplicate request blocked");
                        context.assertTrue(backups.stream().anyMatch(s->s.reason()==Reason.QUIT),"Disconnect creates QUIT snapshot");
                        m.gui.list(staff,id,0);stage[0]++;
                    }
                    case 10 -> {
                        if(!(staff.currentScreenHandler instanceof LockedScreen))return;
                        var listScreen=staff.currentScreenHandler;int manual=-1;
                        for(int slot=0;slot<45;slot++)if(listScreen.getSlot(slot).getStack().getName().getString().contains("MANUAL")){manual=slot;break;}
                        context.assertTrue(manual>=0,"Backup browser shows MANUAL reason and timestamp");
                        listScreen.onSlotClick(manual,0,SlotActionType.PICKUP,staff);
                        var preview=staff.currentScreenHandler;
                        context.assertTrue(preview!=listScreen && preview.getSlot(27).getStack().isOf(Items.PAPER),"Selected backup opens mapped main inventory preview");
                        preview.onSlotClick(27,0,SlotActionType.PICKUP,staff);
                        context.assertTrue(ItemStack.areEqual(original,staff.getInventory().getStack(0)),"Historical extraction receives exact copy without GUI-added lore");
                        for(int slot=0;slot<36;slot++)staff.getInventory().setStack(slot,new ItemStack(Items.STONE,64));
                        preview.onSlotClick(27,0,SlotActionType.PICKUP,staff);
                        context.assertTrue(staff.getInventory().getStack(0).isOf(Items.STONE) && staff.getInventory().getStack(35).getCount()==64,"Full staff inventory rejects extraction without item loss");
                        grant.set(false);preview.onSlotClick(27,0,SlotActionType.PICKUP,staff);
                        context.assertTrue(staff.currentScreenHandler==staff.playerScreenHandler && staff.getInventory().getStack(0).isOf(Items.STONE),"Click rechecks revoked permissions and closes GUI");grant.set(true);
                        m.server.getPlayerManager().saveAllPlayerData();
                        staff.getInventory().clear();staff.getInventory().setStack(0,new ItemStack(Items.EMERALD));
                        var last=m.getClass().getDeclaredField("lastDaily");last.setAccessible(true);last.set(m,java.time.LocalDate.now(SnapshotStore.ZONE).minusDays(1));
                        var daily=m.getClass().getDeclaredMethod("daily");daily.setAccessible(true);daily.invoke(m);stage[0]++;
                    }
                    case 11 -> {
                        var running=m.getClass().getDeclaredField("dailyRunning");running.setAccessible(true);if(running.getBoolean(m))return;
                        future[0]=CompletableFuture.supplyAsync(()-> {try{return List.of(m.store.list(id),m.store.list(staff.getUuid()));}catch(Exception e){throw new CompletionException(e);}},m.io);stage[0]++;
                    }
                    case 12 -> {
                        if(!future[0].isDone())return;
                        @SuppressWarnings("unchecked") var lists=(List<List<SnapshotStore.Snapshot>>)future[0].join();
                        var offlineDaily=lists.get(0).stream().filter(s->s.reason()==Reason.DAILY).findFirst().orElseThrow();
                        var onlineDaily=lists.get(1).stream().filter(s->s.reason()==Reason.DAILY).findFirst().orElseThrow();
                        context.assertTrue(SelectiveData.sameSelection(archived,offlineDaily.player(),Section.FULL),"Daily includes known offline playerdata");
                        var dailyItems=SelectiveData.items(onlineDaily.player(),Section.FULL);
                        context.assertTrue(dailyItems.size()==1 && dailyItems.get(0).item().getString("id").equals("minecraft:emerald"),"Daily online backup uses live state, not saved stone inventory");
                        context.assertTrue(onlineDaily.day().equals(java.time.LocalDate.now(SnapshotStore.ZONE).toString()),"Daily completion uses LA calendar date");
                        var unchanged=lists.get(0).stream().filter(s->s.id().equals(snapshotId[0])).findFirst().orElseThrow();
                        context.assertTrue(unchanged.player().equals(archived),"Extraction and all restores leave archive immutable");
                        m.server.getPlayerManager().remove(staff);
                        System.out.println("ACCSInventoryRollback server lifecycle, online/offline restore, daily, exact extraction, permissions and GUI tests passed");
                        context.complete();stage[0]++;
                    }
                }
            } catch(Throwable error) {throw new RuntimeException("Integration phase "+stage[0]+": "+error,error);}
        });
    }
}
