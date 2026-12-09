package dev.accs.inventoryrollback;

import net.minecraft.*;
import net.minecraft.nbt.*;
import net.minecraft.item.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.registry.*;
import net.minecraft.text.Text;
import org.slf4j.LoggerFactory;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

public final class RollbackTest {
    private static int checks;
    private static final UUID UUID1=UUID.fromString("883407a7-3fa9-4210-a0a0-30098c1e190b");
    private static void check(boolean b,String description){checks++;if(!b)throw new AssertionError(description);}
    @FunctionalInterface interface Test {void run() throws Exception;}
    private static void rejects(Test t,String description) throws Exception {try{t.run();}catch(Exception expected){checks++;return;}throw new AssertionError(description);}
    private static NbtCompound item(String id,int slot,boolean integer) {
        NbtCompound n=new NbtCompound();n.putString("id",id);n.putInt("count",1);if(integer)n.putInt("Slot",slot);else n.putByte("Slot",(byte)slot);return n;
    }
    private static NbtCompound player() {
        NbtCompound n=new NbtCompound();n.putUuid("UUID",UUID1);n.putInt("DataVersion",3955);
        NbtList inv=new NbtList();inv.add(item("minecraft:stone",0,false));inv.add(item("minecraft:iron_boots",100,false));inv.add(item("minecraft:shield",150,false));n.put("Inventory",inv);
        NbtList ender=new NbtList();ender.add(item("minecraft:diamond",26,false));n.put("EnderItems",ender);
        n.putInt("XpLevel",30);n.putInt("XpTotal",1400);n.putFloat("XpP",0.4f);n.putInt("XpSeed",999);
        n.putFloat("Health",17f);n.putInt("foodLevel",19);n.putString("Dimension","minecraft:the_nether");
        NbtList pos=new NbtList();pos.add(NbtDouble.of(123));pos.add(NbtDouble.of(60));pos.add(NbtDouble.of(-777));n.put("Pos",pos);
        NbtCompound unknown=new NbtCompound();unknown.putLong("keep",123456789);n.put("unknown:future-data",unknown);
        NbtCompound cc=new NbtCompound(),trinkets=new NbtCompound(),group=new NbtCompound(),slot=new NbtCompound();
        NbtList trinkItems=new NbtList();trinkItems.add(new NbtCompound());slot.put("Items",trinkItems);
        NbtCompound metadata=new NbtCompound();metadata.putString("unrelated","current modifiers");slot.put("Metadata",metadata);group.put("glove",slot);trinkets.put("hand",group);cc.put(SelectiveData.TRINKETS,trinkets);cc.put("cobblemon:party",unknown.copy());n.put("cardinal_components",cc);
        NbtCompound attachments=new NbtCompound(),holder=new NbtCompound(),containers=new NbtCompound(),container=new NbtCompound();
        container.putString("slot_name","ring");container.putInt("current_size",2);container.putInt("base_size",2);
        container.put("items",new NbtList());container.put("cosmetics",new NbtList());container.putByteArray("render_options",new byte[]{1,0});containers.put("ring",container);
        holder.put("accessories_containers",containers);holder.putString("equip_control","MUST_NOT_CROUCH");attachments.put(SelectiveData.ACCESSORIES,holder);attachments.put("cobblemon:party",unknown.copy());n.put("fabric:attachments",attachments);return n;
    }
    private static void assertUnrelated(NbtCompound before,NbtCompound after,Set<String> changed) {
        check(before.getKeys().equals(after.getKeys()),"No root keys added/removed");
        for(String k:before.getKeys())if(!changed.contains(k))check(Objects.equals(before.get(k),after.get(k)),"Unrelated field retained: "+k);
    }
    public static void main(String[] args) throws Exception {
        boolean itemTests=Boolean.getBoolean("accsir.item-tests");
        if(itemTests){SharedConstants.createGameVersion(); Bootstrap.initialize();}
        NbtCompound current=player(), archive=player();archive.putInt("XpLevel",2);archive.putInt("XpTotal",15);archive.putFloat("XpP",0.9f);
        archive.putFloat("Health",1);archive.putString("Dimension","minecraft:overworld");
        NbtList replacement=new NbtList();replacement.add(item("minecraft:paper",8,false));archive.put("Inventory",replacement);
        for(Section s:List.of(Section.FULL,Section.INVENTORY,Section.XP,Section.ENDER)) {
            NbtCompound frozen=archive.copy(), before=current.copy();var result=SelectiveData.patch(current,archive,s);
            Set<String> keys=s==Section.FULL?Set.of("Inventory","XpLevel","XpTotal","XpP"):s==Section.INVENTORY?Set.of("Inventory"):s==Section.XP?Set.of("XpLevel","XpTotal","XpP"):Set.of("EnderItems");
            assertUnrelated(before,result,keys);check(before.equals(current),"Current input immutable");check(frozen.equals(archive),"Archive input immutable");
            check(SelectiveData.sameSelection(archive,result,s),"Restore selection equality");
        }
        var full=SelectiveData.patch(current,archive,Section.FULL);check(full.getInt("XpLevel")==2 && full.getInt("XpTotal")==15 && full.getFloat("XpP")==0.9f,"All XP values restored exactly");
        check(!SelectiveData.sameSelection(archive,current,Section.FULL),"Detect intervening inventory change");
        NbtCompound trink=SelectiveData.component(archive,Section.TRINKETS).getCompound("hand").getCompound("glove");
        NbtList trinkItems=new NbtList();var trinkItem=item("minecraft:diamond",0,true);trinkItem.remove("Slot");trinkItems.add(trinkItem);trink.put("Items",trinkItems);trink.getCompound("Metadata").putString("unrelated","stale modifiers");
        var restored=SelectiveData.patch(current,archive,Section.TRINKETS);
        assertUnrelated(current,restored,Set.of("cardinal_components"));
        check(restored.getCompound("cardinal_components").get("cobblemon:party").equals(current.getCompound("cardinal_components").get("cobblemon:party")),"Cobblemon CCA untouched");
        check(SelectiveData.component(restored,Section.TRINKETS).getCompound("hand").getCompound("glove").getCompound("Metadata").equals(SelectiveData.component(current,Section.TRINKETS).getCompound("hand").getCompound("glove").getCompound("Metadata")),"Trinkets current modifiers retained");
        check(SelectiveData.items(restored,Section.TRINKETS).size()==1,"Trinkets positional item list");
        var a=SelectiveData.component(archive,Section.ACCESSORIES).getCompound("accessories_containers").getCompound("ring");
        NbtList accessories=new NbtList();accessories.add(item("minecraft:emerald",1,true));a.put("items",accessories);a.putByteArray("render_options",new byte[]{0,0});
        NbtList cosmetics=new NbtList();cosmetics.add(item("minecraft:paper",0,true));a.put("cosmetics",cosmetics);
        var accessoryResult=SelectiveData.patch(current,archive,Section.ACCESSORIES);
        assertUnrelated(current,accessoryResult,Set.of("fabric:attachments"));
        check(accessoryResult.getCompound("fabric:attachments").get("cobblemon:party").equals(current.getCompound("fabric:attachments").get("cobblemon:party")),"Cobblemon attachment untouched");
        check(Arrays.equals(SelectiveData.component(accessoryResult,Section.ACCESSORIES).getCompound("accessories_containers").getCompound("ring").getByteArray("render_options"),new byte[]{1,0}),"Accessories UI preferences retained");
        check(SelectiveData.items(accessoryResult,Section.ACCESSORIES).size()==2,"Accessories cosmetics and functional items");
        check(SelectiveData.accessoriesPreviewIssue(archive).isEmpty(),"Recorded empty or occupied Accessories slots remain available");
        var emptyHolder=player();emptyHolder.getCompound("fabric:attachments").put(SelectiveData.ACCESSORIES,new NbtCompound());
        check(SelectiveData.accessoriesPreviewIssue(emptyHolder).isPresent(),"Lazy empty holder explains missing historical slot data");
        rejects(()->SelectiveData.patch(current,emptyHolder,Section.ACCESSORIES),"Missing archived Accessories layout must not clear current equipment");
        check(SelectiveData.patch(current,emptyHolder,Section.FULL).equals(SelectiveData.patch(current,player(),Section.FULL)),"Missing Accessories data does not affect full inventory restore");
        var noAttachment=player();noAttachment.getCompound("fabric:attachments").remove(SelectiveData.ACCESSORIES);
        check(SelectiveData.accessoriesPreviewIssue(noAttachment).isPresent(),"Pre-Accessories backups explain absent attachment");
        var emptyLayout=player();SelectiveData.component(emptyLayout,Section.ACCESSORIES).put("accessories_containers",new NbtCompound());
        check(SelectiveData.accessoriesPreviewIssue(emptyLayout).isPresent(),"No recorded slot mappings shown as unavailable");
        rejects(()->SelectiveData.patch(current,emptyLayout,Section.ACCESSORIES),"Unrecorded slot mappings cannot clear equipment");
        var invalidLayout=player();SelectiveData.component(invalidLayout,Section.ACCESSORIES).putString("accessories_containers","corrupt");
        check(SelectiveData.accessoriesPreviewIssue(invalidLayout).isPresent(),"Invalid container type cannot enable preview restoration");
        rejects(()->SelectiveData.patch(current,invalidLayout,Section.ACCESSORIES),"Invalid Accessories container type still fails closed");
        var invalid=archive.copy();SelectiveData.component(invalid,Section.ACCESSORIES).getCompound("accessories_containers").getCompound("ring").putInt("current_size",3);
        rejects(()->SelectiveData.patch(current,invalid,Section.ACCESSORIES),"Reject changed Accessories size");
        var badTrink=archive.copy();SelectiveData.component(badTrink,Section.TRINKETS).getCompound("hand").getCompound("glove").getList("Items",10).add(new NbtCompound());
        rejects(()->SelectiveData.patch(current,badTrink,Section.TRINKETS),"Reject changed Trinkets size");
        var missing=archive.copy();missing.remove("Inventory");rejects(()->SelectiveData.patch(current,missing,Section.FULL),"Reject missing inventory");
        var badXp=archive.copy();badXp.putFloat("XpP",Float.NaN);rejects(()->SelectiveData.patch(current,badXp,Section.XP),"Reject invalid XP");
        var duplicate=archive.copy();duplicate.getList("Inventory",10).add(duplicate.getList("Inventory",10).getCompound(0).copy());rejects(()->SelectiveData.patch(current,duplicate,Section.FULL),"Reject duplicate slot");
        var badSlot=archive.copy();badSlot.getList("Inventory",10).getCompound(0).putByte("Slot",(byte)99);rejects(()->SelectiveData.patch(current,badSlot,Section.FULL),"Reject unknown slot");
        Config config=new Config();
        if(itemTests) {
        RegistryWrapper.WrapperLookup registries=RegistryWrapper.WrapperLookup.of(Registries.REGISTRIES.stream().map(Registry::getReadOnlyWrapper));
        ItemStack stack=new ItemStack(Items.PAPER);stack.set(DataComponentTypes.CUSTOM_MODEL_DATA,new net.minecraft.component.type.CustomModelDataComponent(123));stack.set(DataComponentTypes.CUSTOM_NAME,Text.literal("Exact historical item"));stack.set(DataComponentTypes.LORE,new LoreComponent(List.of(Text.literal("Preserve this lore"))));
        NbtCompound encoded=(NbtCompound)stack.encode(registries);var decoded=SelectiveData.decode(encoded,registries);
        check(ItemStack.areEqual(stack,decoded),"Exact custom item component roundtrip");
        var unknown=encoded.copy();unknown.getCompound("components").putString("uninstalled:component","must not disappear");rejects(()->SelectiveData.decode(unknown,registries),"Reject unknown component");
        var unknownItem=encoded.copy();unknownItem.putString("id","uninstalled:modded_item");rejects(()->SelectiveData.decode(unknownItem,registries),"Reject unknown modded item");
        var tooMany=encoded.copy();tooMany.putInt("count",999);rejects(()->SelectiveData.decode(tooMany,registries),"Reject overflow stack");
        var messages=new Messages(config,registries);
        String plain=messages.text("<green><detail></green>","<red>literal").getString();
        check(plain.equals("ACCSInventoryRollback | <red>literal"),"Native Adventure formatting and escaped substitutions");
        }
        Path temp=Files.createTempDirectory("accsir-test-");
        try {
            var store=new SnapshotStore(temp.resolve("snapshots"),config,LoggerFactory.getLogger("RollbackTest"));
            var snapshot=store.save(UUID1,"ReferencePlayer",Reason.MANUAL,current,"");
            check(store.load(UUID1,snapshot.id()).player().equals(current),"Complete NBT including unknown mod data roundtrips");
            NbtCompound changed=snapshot.player();changed.putInt("foodLevel",0);check(snapshot.player().getInt("foodLevel")==19,"Snapshot accessor is immutable");
            check(snapshot.reason()==Reason.MANUAL && snapshot.uuid().equals(UUID1) && snapshot.name().equals("ReferencePlayer"),"Snapshot metadata");
            for(Reason reason:Reason.values())store.save(UUID1,"ReferencePlayer",reason,current,reason==Reason.DAILY?"2026-10-22":"");
            check(store.list(UUID1).stream().map(SnapshotStore.Snapshot::reason).collect(java.util.stream.Collectors.toSet()).size()==6,"Every trigger supported by storage");
            config.retention.put("JOIN",2);for(int i=0;i<4;i++)store.save(UUID1,"ReferencePlayer",Reason.JOIN,current,"");
            check(store.list(UUID1).stream().filter(s->s.reason()==Reason.JOIN).count()==2,"Per-event retention");
            check(store.list(UUID1).stream().anyMatch(s->s.id().equals(snapshot.id())),"Retention leaves other events intact");
            var loaded=store.list(UUID1);check(!loaded.get(0).time().isBefore(loaded.get(loaded.size()-1).time()),"Newest-first ordering");
            rejects(()->store.load(UUID1,"../../outside"),"Reject snapshot path traversal");
            rejects(()->store.save(UUID.randomUUID(),"Bad",Reason.MANUAL,current,""),"Reject wrong UUID");
            Path file=temp.resolve("player.dat");AtomicFiles.write(file,SnapshotStore.compressed(current),false);
            rejects(()->AtomicFiles.write(file,new byte[]{0},false),"Cannot overwrite immutable target");check(SnapshotStore.readPlayer(file).equals(current),"Failed write preserves original");
            AtomicFiles.write(file,SnapshotStore.compressed(full),true);check(SnapshotStore.readPlayer(file).equals(full),"Atomic offline patch roundtrip");
            rejects(()->SnapshotStore.readPlayer(temp.resolve("missing.dat")),"Missing file fails closed");
            Path corrupt=store.root().resolve(UUID1.toString()).resolve(snapshot.id()+".nbt");NbtCompound envelope=SnapshotStore.readPlayer(corrupt);envelope.putByteArray("sha256",new byte[]{1});AtomicFiles.write(corrupt,SnapshotStore.compressed(envelope),true);
            rejects(()->store.load(UUID1,snapshot.id()),"Checksum catches corruption");
            check(store.list(UUID1).stream().noneMatch(s->s.id().equals(snapshot.id())),"Corrupt snapshots skipped without destroying good backups");
            AtomicFiles.write(temp.resolve("bad.dat"),new byte[]{1,2,3},false);rejects(()->SnapshotStore.readPlayer(temp.resolve("bad.dat")),"Corrupt NBT fails closed");
            Path conf=temp.resolve("config.json");Config.load(conf);check(Config.load(conf).retention.get("DAILY")==30,"Config persists daily default");
            Files.writeString(conf,"{broken");rejects(()->Config.load(conf),"Malformed config fails closed");
            // The real supplied fixture is read only, never packaged or changed.
            if(args.length>0) {
                var actual=SnapshotStore.readPlayer(Path.of(args[0]));SnapshotStore.validateIdentity(actual,UUID1);
                var reference=store.save(UUID1,"ReferencePlayer",Reason.MANUAL,actual,"");
                check(store.load(UUID1,reference.id()).player().equals(actual),"Supplied modded playerdata archived without any NBT loss");
                for(Section section:Section.values()) {
                    check(SelectiveData.patch(actual,actual,section).equals(actual),"Supplied fixture identity patch: "+section);
                    SelectiveData.items(actual,section);checks++;
                }
                var actualFull=SelectiveData.patch(actual,archive,Section.FULL);assertUnrelated(actual,actualFull,Set.of("Inventory","XpLevel","XpTotal","XpP"));
                System.out.println("Supplied fixture: DataVersion="+actual.getInt("DataVersion")+", Inventory entries="+actual.getList("Inventory",10).size()+", all unrelated root fields retained");
            }
        } finally {
            try(var paths=Files.walk(temp)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        ZoneId la=SnapshotStore.ZONE;
        LocalDate completed=LocalDate.of(2026,10,21);
        check(DailySchedule.due(Instant.parse("2026-10-22T06:59:59Z"),completed)==null,"No daily backup before LA midnight");
        check(DailySchedule.due(Instant.parse("2026-10-22T07:00:00Z"),completed).equals(LocalDate.of(2026,10,22)),"Daily due at LA midnight");
        check(DailySchedule.due(Instant.parse("2026-10-22T07:00:00Z"),LocalDate.of(2026,10,22))==null,"Completed date not duplicated after restart");
        check(DailySchedule.due(Instant.parse("2026-10-22T20:00:00Z"),LocalDate.of(2026,10,1)).equals(LocalDate.of(2026,10,22)),"Missed days coalesce into current-day catch-up");
        check(DailySchedule.due(Instant.parse("2026-10-22T20:00:00Z"),LocalDate.of(2026,10,23))==null,"Clock rollback does not duplicate daily");
        check(DailySchedule.due(Instant.parse("2026-11-02T07:59:59Z"),LocalDate.of(2026,11,1))==null,"DST fall midnight uses PST offset");
        check(DailySchedule.due(Instant.parse("2026-11-02T08:00:00Z"),LocalDate.of(2026,11,1)).equals(LocalDate.of(2026,11,2)),"DST fall midnight becomes due at correct UTC instant");
        check(Duration.between(LocalDate.of(2026,3,8).atStartOfDay(la),LocalDate.of(2026,3,9).atStartOfDay(la)).toHours()==23,"DST spring day has 23 hours");
        check(Duration.between(LocalDate.of(2026,11,1).atStartOfDay(la),LocalDate.of(2026,11,2).atStartOfDay(la)).toHours()==25,"DST fall day has 25 hours");
        System.out.println("ACCSInventoryRollback: "+checks+" assertions passed");
    }
}
