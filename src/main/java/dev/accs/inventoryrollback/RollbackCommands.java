package dev.accs.inventoryrollback;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.*;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.server.command.*;
import java.util.*;
import static net.minecraft.server.command.CommandManager.*;

public final class RollbackCommands {
    private final InventoryRollbackMod mod;
    private record Pending(UUID target,String snapshot,Section section,long expires) {}
    private final Map<String,Map<String,Pending>> pending=new HashMap<>();
    public RollbackCommands(InventoryRollbackMod mod) {this.mod=mod;}
    private static String actor(ServerCommandSource source) {return source.getEntity()==null?"console:"+source.getName():source.getEntity().getUuidAsString();}
    public static void register(CommandDispatcher<ServerCommandSource> dispatcher,InventoryRollbackMod mod) {
        dispatcher.register(literal("accsir").requires(InventoryRollbackMod::allowed)
            .then(literal("confirm").then(argument("token",StringArgumentType.word()).executes(c->run(c,mod,()->mod.commands.confirm(c.getSource(),StringArgumentType.getString(c,"token"))))))
            .then(argument("player",StringArgumentType.word())
                .executes(c->run(c,mod,()-> {
                    UUID id=mod.resolve(StringArgumentType.getString(c,"player"));
                    if(c.getSource().getPlayer()!=null) mod.gui.list(c.getSource().getPlayerOrThrow(),id,0);
                    else mod.commands.list(c.getSource(),id,0);
                }))
                .then(literal("backup").executes(c->run(c,mod,()->mod.manual(c.getSource(),mod.resolve(StringArgumentType.getString(c,"player"))))))
                .then(literal("list").executes(c->list(c,mod,0)).then(argument("page",IntegerArgumentType.integer(1)).executes(c->list(c,mod,IntegerArgumentType.getInteger(c,"page")-1))))
                .then(literal("restore").then(argument("snapshot",StringArgumentType.word())
                    .then(argument("section",StringArgumentType.word()).suggests((c,b)-> {for(Section s:Section.values())b.suggest(s.name().toLowerCase(Locale.ROOT));return b.buildFuture();})
                        .executes(c->run(c,mod,()->mod.commands.request(c.getSource(),mod.resolve(StringArgumentType.getString(c,"player")),StringArgumentType.getString(c,"snapshot"),Section.valueOf(StringArgumentType.getString(c,"section").toUpperCase(Locale.ROOT))))))))));
    }
    private static int list(CommandContext<ServerCommandSource> c,InventoryRollbackMod m,int page) {return run(c,m,()->m.commands.list(c.getSource(),m.resolve(StringArgumentType.getString(c,"player")),page));}
    private static int run(CommandContext<ServerCommandSource> c,InventoryRollbackMod mod,Throwing task) {
        if(mod.store==null || mod.commands==null){c.getSource().sendError(net.minecraft.text.Text.literal("ACCSInventoryRollback is unavailable; check server logs"));return 0;}
        if(!InventoryRollbackMod.allowed(c.getSource())){mod.messages.send(c.getSource(),"denied","");return 0;}
        try{task.run();return 1;}catch(Exception e){mod.error(c.getSource(),e);return 0;}
    }
    @FunctionalInterface private interface Throwing {void run() throws Exception;}
    public void list(ServerCommandSource source,UUID id,int page) {
        mod.work(()->mod.store.list(id),all-> {
            if(!InventoryRollbackMod.allowed(source)){mod.messages.send(source,"denied","");return;}
            int start=page*10;if(start<0 || start>=all.size()) {mod.messages.send(source,"error","No backups on this page");return;}
            for(var s:all.subList(start,Math.min(all.size(),start+10))) source.sendFeedback(()->mod.messages.text("<yellow><detail></yellow>",s.id()+" | "+s.time().atZone(SnapshotStore.ZONE)+" | "+s.reason()),false);
        },e->mod.error(source,e));
    }
    public void request(ServerCommandSource source,UUID id,String snapshot,Section section) {
        mod.work(()->mod.store.load(id,snapshot),s-> {
            if(!InventoryRollbackMod.allowed(source)){mod.messages.send(source,"denied","");return;}
            String token=UUID.randomUUID().toString();
            pending.computeIfAbsent(actor(source),k->new HashMap<>()).clear();
            pending.get(actor(source)).put(token,new Pending(id,snapshot,section,System.nanoTime()+60_000_000_000L));
            source.sendFeedback(()->mod.messages.text("<yellow><detail></yellow>","Replace "+section+" for "+id+" using "+snapshot),false);
            mod.messages.send(source,"confirm",token);
        },e->mod.error(source,e));
    }
    private void confirm(ServerCommandSource source,String token) {
        if(!InventoryRollbackMod.allowed(source)){mod.messages.send(source,"denied","");return;}
        var map=pending.get(actor(source)); Pending p=map==null?null:map.remove(token);
        if(p==null || System.nanoTime()>p.expires()) throw new IllegalArgumentException("Confirmation expired or invalid; request restore again");
        mod.restore(source,p.target(),p.snapshot(),p.section());
    }
}
