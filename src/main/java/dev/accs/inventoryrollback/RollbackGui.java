package dev.accs.inventoryrollback;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.*;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.IntConsumer;

public final class RollbackGui {
    private final InventoryRollbackMod mod;
    private final Map<UUID,Long> generations=new HashMap<>();
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss z").withZone(SnapshotStore.ZONE);
    public RollbackGui(InventoryRollbackMod mod){this.mod=mod;}
    private ItemStack control(Item item,String title) {
        ItemStack s=new ItemStack(item);s.set(DataComponentTypes.CUSTOM_NAME,mod.messages.text("<yellow><detail></yellow>",title));return s;
    }
    private boolean allowed(ServerPlayerEntity staff) {
        if(!InventoryRollbackMod.allowed(staff)){mod.messages.send(staff.getCommandSource(),"denied","");staff.closeHandledScreen();return false;}
        return !staff.isDisconnected();
    }
    private void open(ServerPlayerEntity staff,String title,SimpleInventory inv,IntConsumer clicks) {
        if(!allowed(staff))return;
        staff.openHandledScreen(new SimpleNamedScreenHandlerFactory((id,inventory,p)->new LockedScreen(id,inventory,inv,slot->{
            if(!allowed(staff))return;
            try{clicks.accept(slot);}catch(Exception e){mod.error(staff.getCommandSource(),e);}
        }),mod.messages.text("<white><detail></white>",title)));
    }
    public void list(ServerPlayerEntity staff,UUID target,int page) {
        if(!allowed(staff))return;
        if(!staff.currentScreenHandler.getCursorStack().isEmpty()){mod.messages.send(staff.getCommandSource(),"error","Put down your cursor item before opening backups");return;}
        long generation=generations.merge(staff.getUuid(),1L,Long::sum);
        var previous=staff.currentScreenHandler;
        mod.work(()->mod.store.list(target),backups-> {
            if(!allowed(staff) || generations.getOrDefault(staff.getUuid(),0L)!=generation || staff.currentScreenHandler!=previous)return;
            int pages=Math.max(1,(backups.size()+44)/45), actual=Math.max(0,Math.min(page,pages-1));
            SimpleInventory inv=new SimpleInventory(54);Map<Integer,SnapshotStore.Snapshot> shown=new HashMap<>();
            for(int i=0;i<45 && actual*45+i<backups.size();i++) {
                var s=backups.get(actual*45+i);shown.put(i,s);
                inv.setStack(i,control(Items.CHEST,DATE.format(s.time())+" | "+s.reason()));
            }
            inv.setStack(45,control(Items.ARROW,"Previous page"));inv.setStack(49,control(Items.PAPER,mod.name(target)+" | "+(actual+1)+"/"+pages+" | newest first"));
            inv.setStack(53,control(Items.ARROW,"Next page"));
            open(staff,"Backups "+(actual+1)+"/"+pages,inv,slot-> {
                if(shown.containsKey(slot)) preview(staff,target,shown.get(slot),Section.FULL,0,actual);
                else if(slot==45 && actual>0)list(staff,target,actual-1);
                else if(slot==53 && actual+1<pages)list(staff,target,actual+1);
            });
        },e->mod.error(staff.getCommandSource(),e));
    }
    private void preview(ServerPlayerEntity staff,UUID target,SnapshotStore.Snapshot backup,Section section,int page,int listPage) {
        if(!allowed(staff))return;
        var data=backup.player();
        Optional<String> unavailable=section==Section.ACCESSORIES?SelectiveData.accessoriesPreviewIssue(data):Optional.empty();
        var raw=unavailable.isPresent()?List.<SelectiveData.SlotData>of():SelectiveData.items(data,section);
        // Decode all entries before displaying or handing out even one item.
        List<ItemStack> stacks=new ArrayList<>();for(var r:raw)stacks.add(SelectiveData.decode(r.item(),mod.server.getRegistryManager()));
        SimpleInventory inv=new SimpleInventory(54);Map<Integer,ItemStack> extracts=new HashMap<>();
        int pages=Math.max(1,(raw.size()+44)/45), actual=Math.max(0,Math.min(page,pages-1));
        for(int i=0;i<raw.size();i++) {
            int slot;
            if(section==Section.FULL) {
                int stored=raw.get(i).slot();slot=stored<9?27+stored:stored<36?stored-9:stored>=100&&stored<=103?36+(stored-100):stored==150?40:-1;
                if(slot<0)throw new IllegalArgumentException("Unsupported inventory preview slot");
            } else {if(i<actual*45 || i>=actual*45+45)continue;slot=i-actual*45;}
            ItemStack exact=stacks.get(i);extracts.put(slot,exact.copy());
            ItemStack display=exact.copy();
            List<Text> lore=new ArrayList<>(display.getOrDefault(DataComponentTypes.LORE,LoreComponent.DEFAULT).lines());
            lore.add(Text.literal("Left click: receive exact historical copy"));
            lore.add(Text.literal(section==Section.FULL?"Inventory slot "+raw.get(i).slot():raw.get(i).mapping()+" slot "+raw.get(i).slot()));
            display.set(DataComponentTypes.LORE,new LoreComponent(lore));inv.setStack(slot,display);
        }
        if(section==Section.FULL)inv.setStack(41,control(Items.EXPERIENCE_BOTTLE,"XP level "+data.getInt("XpLevel")+" | total "+data.getInt("XpTotal")+" | progress "+data.getFloat("XpP")));
        inv.setStack(45,control(Items.ARROW,"Back to backup list"));
        inv.setStack(46,control(Items.ENDER_CHEST,"View Ender Chest"));inv.setStack(47,control(Items.LEATHER_BOOTS,"View Trinkets"));inv.setStack(48,control(Items.CHAINMAIL_CHESTPLATE,"View Accessories"));
        if(unavailable.isPresent()) {
            inv.setStack(22,control(Items.PAPER,"Accessories data unavailable"));
            inv.getStack(22).set(DataComponentTypes.LORE,new LoreComponent(List.of(Text.literal(unavailable.get()))));
            inv.setStack(49,control(Items.BARRIER,"Accessories restore unavailable for this backup"));
        } else inv.setStack(49,control(Items.LIME_CONCRETE,section==Section.FULL?"Restore inventory, armor, offhand + XP":"Restore "+section));
        if(section==Section.FULL) {
            inv.setStack(50,control(Items.CHEST,"Restore inventory only"));inv.setStack(51,control(Items.EXPERIENCE_BOTTLE,"Restore XP only"));
        } else inv.setStack(50,control(Items.CHEST,"Back to main inventory preview"));
        if(section!=Section.FULL && actual>0)inv.setStack(52,control(Items.ARROW,"Previous section page"));
        if(section!=Section.FULL && actual+1<pages)inv.setStack(53,control(Items.ARROW,"Next section page"));
        open(staff,section+" | "+DATE.format(backup.time()),inv,slot-> {
            if(extracts.containsKey(slot)){extract(staff,target,backup,section,slot,extracts.get(slot));return;}
            switch(slot) {
                case 45->list(staff,target,listPage);
                case 46->preview(staff,target,backup,Section.ENDER,0,listPage);
                case 47->preview(staff,target,backup,Section.TRINKETS,0,listPage);
                case 48->preview(staff,target,backup,Section.ACCESSORIES,0,listPage);
                case 49->{if(unavailable.isEmpty())confirm(staff,target,backup,section,listPage);else mod.messages.send(staff.getCommandSource(),"error",unavailable.get());}
                case 50->{if(section==Section.FULL)confirm(staff,target,backup,Section.INVENTORY,listPage);else preview(staff,target,backup,Section.FULL,0,listPage);}
                case 51->{if(section==Section.FULL)confirm(staff,target,backup,Section.XP,listPage);}
                case 52->{if(section!=Section.FULL && actual>0)preview(staff,target,backup,section,actual-1,listPage);}
                case 53->{if(section!=Section.FULL && actual+1<pages)preview(staff,target,backup,section,actual+1,listPage);}
            }
        });
    }
    private void confirm(ServerPlayerEntity staff,UUID target,SnapshotStore.Snapshot backup,Section section,int listPage) {
        SimpleInventory inv=new SimpleInventory(54);
        inv.setStack(4,control(Items.PAPER,"Replace "+section+" for "+mod.name(target)+" from "+DATE.format(backup.time())));
        inv.setStack(22,control(Items.LIME_CONCRETE,"CONFIRM replacement (safety backup first)"));inv.setStack(45,control(Items.ARROW,"Cancel / Back"));
        long deadline=System.nanoTime()+60_000_000_000L;
        open(staff,"Confirm "+section,inv,slot-> {
            if(slot==45)preview(staff,target,backup,Section.FULL,0,listPage);
            if(slot==22) {
                staff.closeHandledScreen();
                if(System.nanoTime()>deadline){mod.messages.send(staff.getCommandSource(),"error","Confirmation expired");return;}
                mod.restore(staff.getCommandSource(),target,backup.id(),section);
            }
        });
    }
    private void extract(ServerPlayerEntity staff,UUID target,SnapshotStore.Snapshot backup,Section section,int slot,ItemStack exact) {
        if(!allowed(staff))return;
        int empty=staff.getInventory().getEmptySlot();
        if(empty<0){mod.messages.send(staff.getCommandSource(),"space","");return;}
        staff.getInventory().setStack(empty,exact.copy());staff.getInventory().markDirty();staff.currentScreenHandler.syncState();
        InventoryRollbackMod.LOG.info("EXTRACT actor={} target={} snapshot={} section={} guiSlot={} item={} count={}",staff.getUuid(),target,backup.id(),section,slot,net.minecraft.registry.Registries.ITEM.getId(exact.getItem()),exact.getCount());
        mod.messages.send(staff.getCommandSource(),"copied","");
    }
}
