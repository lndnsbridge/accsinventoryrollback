package dev.accs.inventoryrollback;

import net.minecraft.nbt.*;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.RegistryWrapper;
import java.util.*;

/** Explicit allowlist: never deserialize an entire archived player into a live entity. */
public final class SelectiveData {
    public static final String TRINKETS = "trinkets:trinkets", ACCESSORIES = "accessories:inventory_holder";
    public record SlotData(String mapping, int slot, NbtCompound item) {}
    private SelectiveData() {}
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalArgumentException(message); }
    public static NbtCompound compound(NbtCompound n, String key) {
        require(n.contains(key, NbtElement.COMPOUND_TYPE), "Missing/invalid compound: " + key); return n.getCompound(key);
    }
    public static NbtList list(NbtCompound n, String key) {
        require(n.contains(key, NbtElement.LIST_TYPE), "Missing/invalid item list: " + key);
        NbtList l = (NbtList)n.get(key);
        require(l.isEmpty() || l.getHeldType() == NbtElement.COMPOUND_TYPE, "Non-compound item list: " + key); return l;
    }
    public static NbtCompound component(NbtCompound n, Section section) {
        return section == Section.TRINKETS ? compound(compound(n,"cardinal_components"),TRINKETS)
            : compound(compound(n,"fabric:attachments"),ACCESSORIES);
    }
    /** Read-only previews may explain absent historical data; restores still require a full layout. */
    public static Optional<String> accessoriesPreviewIssue(NbtCompound data) {
        if(!data.contains("fabric:attachments",NbtElement.COMPOUND_TYPE)
            || !data.getCompound("fabric:attachments").contains(ACCESSORIES,NbtElement.COMPOUND_TYPE))
            return Optional.of("No Accessories data was recorded in this backup. Accessories restore is unavailable.");
        NbtCompound holder=data.getCompound("fabric:attachments").getCompound(ACCESSORIES);
        if(!holder.contains("accessories_containers",NbtElement.COMPOUND_TYPE))
            return Optional.of("Accessories slot data was not recorded in this backup. Use a newer backup; Accessories restore is unavailable.");
        if(holder.getCompound("accessories_containers").isEmpty())
            return Optional.of("No Accessories slot mappings were recorded in this backup. Accessories restore is unavailable.");
        return Optional.empty();
    }
    private static Set<String> paths(NbtCompound n, Section s) {
        Set<String> result = new TreeSet<>(); NbtCompound component = component(n,s);
        if (s == Section.TRINKETS) {
            for (String group : component.getKeys()) {
                NbtCompound slots = compound(component,group);
                for (String slot : slots.getKeys()) {
                    list(compound(slots,slot),"Items"); result.add(group+"/"+slot);
                }
            }
        } else {
            NbtCompound containers = compound(component,"accessories_containers");
            for (String name : containers.getKeys()) {
                NbtCompound container = compound(containers,name);
                require(name.equals(container.getString("slot_name")), "Accessories slot_name mismatch: " + name);
                require(container.contains("current_size",NbtElement.INT_TYPE) && container.getInt("current_size") >= 0 && container.getInt("current_size") <= 1024, "Invalid Accessories size");
                list(container,"items"); list(container,"cosmetics"); result.add(name);
            }
        }
        require(!result.isEmpty(), "No supported slot mappings found"); return result;
    }
    public static NbtCompound patch(NbtCompound current, NbtCompound archived, Section s) {
        NbtCompound out = current.copy();
        switch (s) {
            case FULL -> { copyInventory(out,archived); copyXp(out,archived); }
            case INVENTORY -> copyInventory(out,archived);
            case XP -> copyXp(out,archived);
            case ENDER -> { validateSlots(list(archived,"EnderItems"),true,27); out.put("EnderItems",archived.get("EnderItems").copy()); }
            case TRINKETS, ACCESSORIES -> {
                Set<String> oldPaths = paths(archived,s), newPaths=paths(current,s);
                require(oldPaths.equals(newPaths), "Mod slot mappings changed; restore aborted");
                NbtCompound from=component(archived,s), to=component(out,s);
                for (String path : oldPaths) {
                    if (s == Section.TRINKETS) {
                        String[] p=path.split("/",-1); require(p.length==2,"Invalid Trinkets mapping");
                        NbtCompound a=compound(compound(from,p[0]),p[1]), b=compound(compound(to,p[0]),p[1]);
                        require(list(a,"Items").size()==list(b,"Items").size(),"Trinkets slot count changed");
                        require(list(a,"Items").size()<=1024,"Too many Trinkets slots");
                        b.put("Items",a.get("Items").copy()); // Preserve current slot Metadata and modifiers.
                    } else {
                        NbtCompound a=compound(compound(from,"accessories_containers"),path), b=compound(compound(to,"accessories_containers"),path);
                        int size=a.getInt("current_size"); require(size==b.getInt("current_size"),"Accessories slot count changed");
                        for (String key : List.of("items","cosmetics")) {
                            validateSlots(list(a,key),false,size); b.put(key,a.get(key).copy());
                        }
                    }
                }
            }
        }
        return out;
    }
    private static void copyInventory(NbtCompound out, NbtCompound a) {
        NbtList l=list(a,"Inventory"); validateSlots(l,true,41);
        for (NbtElement e : l) { int slot=((NbtCompound)e).getByte("Slot") & 255; require(slot<=35 || slot>=100&&slot<=103 || slot==150,"Unsupported inventory slot " + slot); }
        out.put("Inventory",l.copy());
    }
    private static void copyXp(NbtCompound out, NbtCompound a) {
        require(a.contains("XpLevel",NbtElement.INT_TYPE) && a.contains("XpTotal",NbtElement.INT_TYPE) && a.contains("XpP",NbtElement.FLOAT_TYPE),"Missing/invalid XP");
        require(a.getInt("XpLevel")>=0 && a.getInt("XpTotal")>=0 && Float.isFinite(a.getFloat("XpP")) && a.getFloat("XpP")>=0 && a.getFloat("XpP")<=1,"Invalid XP range");
        for (String k : List.of("XpLevel","XpTotal","XpP")) out.put(k,a.get(k).copy());
    }
    public static void validateSlots(NbtList l, boolean byteSlot, int size) {
        Set<Integer> seen = new HashSet<>();
        for (NbtElement e:l) {
            NbtCompound n=(NbtCompound)e;
            require(n.contains("Slot",byteSlot?NbtElement.BYTE_TYPE:NbtElement.INT_TYPE),"Missing/invalid item Slot");
            int slot=byteSlot?n.getByte("Slot")&255:n.getInt("Slot");
            require(slot>=0 && (size==41 || slot<size) && seen.add(slot),"Invalid/duplicate item Slot");
            require(n.contains("id",NbtElement.STRING_TYPE) && n.contains("count",NbtElement.INT_TYPE) && n.getInt("count")>0,"Invalid item encoding");
        }
    }
    public static List<SlotData> items(NbtCompound data, Section s) {
        List<SlotData> result = new ArrayList<>();
        if (s==Section.XP) return result;
        if (s==Section.FULL || s==Section.INVENTORY || s==Section.ENDER) {
            NbtList l=list(data,s==Section.ENDER?"EnderItems":"Inventory"); validateSlots(l,true,s==Section.ENDER?27:41);
            for (NbtElement e:l) { var n=(NbtCompound)e; result.add(new SlotData("",n.getByte("Slot")&255,n.copy())); }
        } else {
            var c=component(data,s);
            for (String path:paths(data,s)) {
                if (s==Section.TRINKETS) {
                    String[] p=path.split("/",-1); NbtList l=list(compound(compound(c,p[0]),p[1]),"Items");
                    for(int i=0;i<l.size();i++) if(!l.getCompound(i).isEmpty()) result.add(new SlotData(path,i,l.getCompound(i).copy()));
                } else {
                    var container=compound(compound(c,"accessories_containers"),path);
                    for(String key:List.of("items","cosmetics")) {
                        NbtList l=list(container,key); validateSlots(l,false,container.getInt("current_size"));
                        for(NbtElement e:l) { var n=(NbtCompound)e; result.add(new SlotData(path+"/"+key,n.getInt("Slot"),n.copy())); }
                    }
                }
            }
        }
        return result;
    }
    public static ItemStack decode(NbtCompound n, RegistryWrapper.WrapperLookup registries) {
        require(n.contains("id",NbtElement.STRING_TYPE) && n.contains("count",NbtElement.INT_TYPE),"Missing item id/count");
        var decoded=ItemStack.CODEC.parse(registries.getOps(NbtOps.INSTANCE),n);
        ItemStack stack=decoded.result().orElseThrow(()->new IllegalArgumentException("Unknown or invalid item/components: "+decoded.error().map(Object::toString).orElse("empty")));
        require(!stack.isEmpty() && stack.getCount()>0 && stack.getCount()<=stack.getMaxCount(),"Invalid item count; refusing lossy restore");
        // Unknown component codecs may silently drop data: roundtrip must retain every stored component.
        NbtCompound encoded=(NbtCompound)stack.encode(registries);
        if(n.contains("components")) require(Objects.equals(n.get("components"),encoded.get("components")),"Item components cannot roundtrip exactly on this server");
        require(n.getString("id").equals(encoded.getString("id")) && n.getInt("count")==encoded.getInt("count"),"Item cannot roundtrip exactly");
        return stack;
    }
    public static void validateItems(NbtCompound data, Section s, RegistryWrapper.WrapperLookup registries) {
        for (SlotData item:items(data,s)) decode(item.item(),registries);
    }
    public static boolean sameSelection(NbtCompound a, NbtCompound b, Section s) {
        // Applying a to b is a no-op iff the fields that a restore can modify have not changed.
        return patch(b,a,s).equals(b);
    }
}
