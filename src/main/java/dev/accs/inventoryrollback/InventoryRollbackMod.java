package dev.accs.inventoryrollback;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.util.WorldSavePath;
import net.minecraft.SharedConstants;
import me.lucko.fabric.api.permissions.v0.Permissions;
import org.slf4j.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.io.IOException;

public final class InventoryRollbackMod implements ModInitializer {
    static InventoryRollbackMod instance;
    public static final Logger LOG=LoggerFactory.getLogger("ACCSInventoryRollback");
    public static final String PERMISSION="accsinventoryrollback.admin";
    private static final Map<UUID,CompletableFuture<?>> OFFLINE=new ConcurrentHashMap<>();
    public MinecraftServer server;
    public SnapshotStore store;
    public Messages messages;
    public Config config;
    public Path playerDir;
    final ExecutorService io=Executors.newSingleThreadExecutor(r->new Thread(r,"ACCSInventoryRollback-IO"));
    final Set<UUID> restoring=new HashSet<>(); // Server thread only.
    final Map<String,UUID> names=new ConcurrentHashMap<>();
    private final Map<UUID,NbtCompound> deathCandidates=new HashMap<>();
    private volatile LocalDate lastDaily;
    private boolean dailyRunning;
    private long nextDailyCheck;
    public RollbackCommands commands;
    public RollbackGui gui;

    @Override public void onInitialize() {
        instance=this;
        ServerLifecycleEvents.SERVER_STARTED.register(this::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(s-> {
            // Minecraft disconnects players later. Capture their final available state before draining IO.
            for(var p:s.getPlayerManager().getPlayerList()) snapshot(p,Reason.QUIT);
            io.shutdown(); try { if(!io.awaitTermination(30,TimeUnit.SECONDS)) LOG.error("Backup IO has not drained after 30 seconds; continuing shutdown with worker alive"); }
            catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        ServerPlayConnectionEvents.JOIN.register((h,sender,s)-> { names.put(h.player.getName().getString().toLowerCase(Locale.ROOT),h.player.getUuid()); snapshot(h.player,Reason.JOIN); });
        ServerPlayConnectionEvents.DISCONNECT.register((h,s)->queueQuitBackup(h.player,s));
        // Capture a candidate before any drops. Only AFTER_DEATH commits it, so cancelled deaths leave no snapshot.
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity,source,amount)-> {
            if(entity instanceof ServerPlayerEntity p) {
                try { deathCandidates.put(p.getUuid(),serialize(p)); } catch(Exception e) { LOG.error("Pre-death serialization failed for {}",p.getUuid(),e); }
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity,source)-> {
            if(entity instanceof ServerPlayerEntity p) {
                var before=deathCandidates.remove(p.getUuid());
                if(before!=null) saveDetached(p.getUuid(),p.getName().getString(),Reason.DEATH,before,"");
                else LOG.error("Death completed without pre-death data for {}",p.getUuid());
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(s-> { deathCandidates.clear(); if(store!=null && System.currentTimeMillis()>=nextDailyCheck) { nextDailyCheck=System.currentTimeMillis()+10000; daily(); } });
        CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)->RollbackCommands.register(dispatcher,this));
    }
    private void start(MinecraftServer s) {
        server=s; playerDir=s.getSavePath(WorldSavePath.PLAYERDATA);
        try {
            config=Config.load(FabricLoader.getInstance().getConfigDir().resolve("ACCS/inventory-rollback.json"));
            store=new SnapshotStore(s.getSavePath(WorldSavePath.ROOT).resolve("ACCS/inventory-rollback"),config,LOG);
            messages=new Messages(config,s.getRegistryManager()); commands=new RollbackCommands(this); gui=new RollbackGui(this);
            work(()-> {
                Path marker=store.root().resolve("last-daily.txt");
                if(Files.exists(marker)) {
                    try { lastDaily=LocalDate.parse(Files.readString(marker).trim()); }
                    catch(Exception e) { LOG.error("Invalid daily marker; a catch-up run will be attempted",e); }
                }
                Path cache=s.getRunDirectory().resolve("usercache.json");
                if(Files.isRegularFile(cache)) {
                    try {
                        var array=com.google.gson.JsonParser.parseString(Files.readString(cache)).getAsJsonArray();
                        for(var e:array) { var o=e.getAsJsonObject(); names.put(o.get("name").getAsString().toLowerCase(Locale.ROOT),UUID.fromString(o.get("uuid").getAsString())); }
                    } catch(Exception e) { LOG.warn("Cannot read cached player names; UUID commands remain available",e); }
                }
                return true;
            },ignored->daily());
            LOG.info("ACCSInventoryRollback enabled. Data: {}",store.root());
        } catch(Exception e) { store=null; LOG.error("ACCSInventoryRollback disabled: configuration/startup failure",e); }
    }
    public static boolean allowed(ServerCommandSource source) { return Permissions.check(source,PERMISSION,4); }
    public static boolean allowed(ServerPlayerEntity player) { return Permissions.check(player,PERMISSION,4); }
    public static NbtCompound serialize(ServerPlayerEntity player) {
        if(!player.getServer().isOnThread()) throw new IllegalStateException("Minecraft serialization off server thread");
        LiveSections.prepareSerialization(player);
        NbtCompound n=new NbtCompound(); player.writeNbt(n);
        n.putInt("DataVersion",SharedConstants.getGameVersion().getSaveVersion().getId()); return n;
    }
    public static void awaitOffline(UUID uuid) {
        CompletableFuture<?> future=OFFLINE.get(uuid);
        if(future!=null) { try { future.join(); } catch(CompletionException e) { LOG.error("Offline operation failed before login for {}",uuid,e); } }
    }
    public <T> void work(Callable<T> task, Consumer<T> done) { work(task,done,e->LOG.error("Inventory rollback operation failed",e)); }
    public <T> void work(Callable<T> task, Consumer<T> done, Consumer<Throwable> failure) {
        CompletableFuture.supplyAsync(()-> { try{return task.call();}catch(Exception e){throw new CompletionException(e);} },io)
            .whenComplete((value,error)->server.execute(()-> { if(error!=null) failure.accept(error.getCause()==null?error:error.getCause()); else { try{done.accept(value);}catch(Exception e){failure.accept(e);} } }));
    }
    public void error(ServerCommandSource source, Throwable e) {
        LOG.error("Admin operation failed for {}",source.getName(),e); messages.send(source,"error",Objects.toString(e.getMessage(),e.getClass().getSimpleName()));
    }
    public void snapshot(ServerPlayerEntity player, Reason reason) {
        if(store==null || io.isShutdown()) return;
        try { saveDetached(player.getUuid(),player.getName().getString(),reason,serialize(player),""); }
        catch(Exception e) { LOG.error("Backup serialization failed {} {}",player.getUuid(),reason,e); }
    }
    void queueQuitBackup(ServerPlayerEntity player,MinecraftServer currentServer) {
        Runnable backup=()-> { if(!io.isShutdown()) snapshot(player,Reason.QUIT); };
        if(currentServer.isOnThread()) backup.run();
        else currentServer.execute(backup);
    }
    private void saveDetached(UUID id,String name,Reason reason,NbtCompound n,String day) {
        // Serialize on the server thread, compress and write a detached copy on the single IO worker.
        NbtCompound copy=n.copy();
        CompletableFuture.runAsync(()-> { try { store.save(id,name,reason,copy,day); } catch(Exception e){LOG.error("Backup failed {} {}",id,reason,e);} },io);
    }
    public UUID resolve(String input) {
        try { return UUID.fromString(input); } catch(IllegalArgumentException ignored) {}
        var online=server.getPlayerManager().getPlayer(input); if(online!=null) return online.getUuid();
        UUID uuid=names.get(input.toLowerCase(Locale.ROOT));
        if(uuid==null) throw new IllegalArgumentException("Unknown cached player name; use their UUID"); return uuid;
    }
    public String name(UUID uuid) {
        var p=server.getPlayerManager().getPlayer(uuid); if(p!=null) return p.getName().getString();
        return names.entrySet().stream().filter(e->e.getValue().equals(uuid)).map(Map.Entry::getKey).findFirst().orElse(uuid.toString());
    }
    public void manual(ServerCommandSource source,UUID uuid) {
        if(!allowed(source)) {messages.send(source,"denied","");return;}
        String name=name(uuid); var online=server.getPlayerManager().getPlayer(uuid);
        if(online!=null) {
            var data=serialize(online);
            work(()->store.save(uuid,name,Reason.MANUAL,data,""),s->{LOG.info("BACKUP actor={} target={} id={}",source.getName(),uuid,s.id());messages.send(source,"saved",s.id());},e->error(source,e));
        } else offline(uuid,()->store.save(uuid,name,Reason.MANUAL,SnapshotStore.readPlayer(playerDir.resolve(uuid+".dat")),""),s->{LOG.info("BACKUP actor={} target={} id={}",source.getName(),uuid,s.id());messages.send(source,"saved",s.id());},e->error(source,e));
    }
    /** Reserve before queuing IO. Login waits for worker completion, never for a server-thread callback. */
    private <T> void offline(UUID uuid,Callable<T> task,Consumer<T> done,Consumer<Throwable> failure) {
        CompletableFuture<T> gate=new CompletableFuture<>();
        if(OFFLINE.putIfAbsent(uuid,gate)!=null) {failure.accept(new IllegalStateException("An offline operation is already running for this player"));return;}
        io.execute(()-> {
            T value=null; Throwable error=null;
            try {value=task.call();gate.complete(value);} catch(Throwable e){error=e;gate.completeExceptionally(e);}
            finally {OFFLINE.remove(uuid,gate);}
            T completed=value; Throwable problem=error;
            server.execute(()-> {if(problem==null) done.accept(completed);else failure.accept(problem);});
        });
    }
    public void restore(ServerCommandSource actor,UUID uuid,String snapshotId,Section section) {
        if(!allowed(actor)) {messages.send(actor,"denied","");return;}
        if(!restoring.add(uuid)) {messages.send(actor,"error","A restore is already running for this player");return;}
        LOG.info("RESTORE_REQUEST actor={} target={} snapshot={} section={}",actor.getName(),uuid,snapshotId,section);
        Consumer<Throwable> fail=e->{restoring.remove(uuid);error(actor,e);};
        work(()->store.load(uuid,snapshotId),snapshot-> {
            if(!allowed(actor)) {restoring.remove(uuid);messages.send(actor,"denied","");return;}
            NbtCompound archived=snapshot.player();
            if(archived.getInt("DataVersion")!=SharedConstants.getGameVersion().getSaveVersion().getId()) throw new IllegalArgumentException("Snapshot DataVersion differs; automatic migration is not safe for modded data");
            SelectiveData.validateItems(archived,section,server.getRegistryManager());
            var online=server.getPlayerManager().getPlayer(uuid);
            if(online!=null) {
                if(online.isDead() || online.isDisconnected()) throw new IllegalArgumentException("Wait until the target has respawned and connected");
                if(!online.currentScreenHandler.getCursorStack().isEmpty()) throw new IllegalArgumentException("Target must put down their cursor item before restoration");
                online.closeHandledScreen();
                NbtCompound before=serialize(online), target=SelectiveData.patch(before,archived,section);
                try { LiveSections.prepare(online,target,section); } // Resolve APIs and all stacks before safety IO/mutation.
                catch(ReflectiveOperationException e) { throw new IllegalArgumentException("Installed mod API is unsupported; no inventory changed",e); }
                String liveName=online.getGameProfile().getName();
                work(()->store.save(uuid,liveName,Reason.PRE_RESTORE,before,""),safety-> {
                    try {
                        if(!allowed(actor)) throw new IllegalArgumentException("Permission was revoked");
                        if(server.getPlayerManager().getPlayer(uuid)!=online || online.isDisconnected() || online.isDead()) throw new IllegalArgumentException("Target disconnected or died; retry restore");
                        if(!online.currentScreenHandler.getCursorStack().isEmpty() || online.currentScreenHandler!=online.playerScreenHandler) throw new IllegalArgumentException("Target opened a container; retry restore");
                        if(!SelectiveData.sameSelection(before,serialize(online),section)) throw new IllegalArgumentException("Target inventory changed during safety backup; retry while they are idle");
                        // Refresh optional inventory references after the asynchronous wait.
                        LiveSections.apply(online,target,section,LiveSections.prepare(online,target,section));
                        completed(actor,uuid,snapshotId,section,safety.id());
                    } catch(Exception e) {fail.accept(e);}
                },fail);
            } else {
                String name=name(uuid);
                offline(uuid,()-> {
                    Path path=playerDir.resolve(uuid+".dat"); byte[] original=Files.readAllBytes(path);
                    NbtCompound current=SnapshotStore.decode(original); SnapshotStore.validateIdentity(current,uuid);
                    if(current.getInt("DataVersion")!=archived.getInt("DataVersion")) throw new IOException("Current and archived DataVersion differ");
                    NbtCompound target=SelectiveData.patch(current,archived,section);
                    var safety=store.save(uuid,name,Reason.PRE_RESTORE,current,"");
                    byte[] output=SnapshotStore.compressed(target);
                    if(!Arrays.equals(original,Files.readAllBytes(path))) throw new IOException("Playerdata changed externally; restore aborted");
                    AtomicFiles.write(path,output,true);
                    return safety.id();
                },safety->completed(actor,uuid,snapshotId,section,safety),fail);
            }
        },fail);
    }
    private void completed(ServerCommandSource actor,UUID uuid,String id,Section s,String safety) {
        restoring.remove(uuid); LOG.info("RESTORE actor={} target={} snapshot={} section={} preRestore={}",actor.getName(),uuid,id,s,safety);
        messages.send(actor,"restored",uuid+" / "+s+" / safety "+safety);
    }
    private void daily() {
        if(dailyRunning || io.isShutdown()) return;
        LocalDate today=DailySchedule.due(Instant.now(),lastDaily);
        if(today==null) return;
        dailyRunning=true;
        work(()-> {
            Set<UUID> ids=new HashSet<>();
            if(Files.isDirectory(playerDir)) try(var stream=Files.list(playerDir)) {
                for(Path p:stream.filter(p->p.getFileName().toString().endsWith(".dat")).toList()) {
                    String f=p.getFileName().toString(); try {ids.add(UUID.fromString(f.substring(0,f.length()-4)));}catch(IllegalArgumentException ignored){}
                }
            }
            return ids;
        },ids-> {
            server.getPlayerManager().getPlayerList().forEach(p->ids.add(p.getUuid()));
            List<CompletableFuture<Boolean>> tasks=new ArrayList<>();
            for(UUID id:ids) {
                var online=server.getPlayerManager().getPlayer(id); String name=name(id);
                NbtCompound live;
                try {live=online==null?null:serialize(online);} catch(Exception e){LOG.error("Daily serialization failed {}",id,e);tasks.add(CompletableFuture.completedFuture(false));continue;}
                CompletableFuture<Boolean> done=new CompletableFuture<>(); tasks.add(done);
                Callable<Boolean> save=()-> {
                    if(store.list(id).stream().anyMatch(s->s.reason()==Reason.DAILY && s.day().equals(today.toString()))) return true;
                    NbtCompound data=live==null?SnapshotStore.readPlayer(playerDir.resolve(id+".dat")):live;
                    store.save(id,name,Reason.DAILY,data,today.toString());return true;
                };
                if(live==null) {
                    // The future used for login completes entirely on IO, including errors.
                    CompletableFuture<Boolean> gate=new CompletableFuture<>();
                    if(OFFLINE.putIfAbsent(id,gate)!=null) {done.complete(false);continue;}
                    io.execute(()-> {try{boolean ok=save.call();done.complete(ok);gate.complete(ok);}catch(Exception e){LOG.error("Daily backup failed {}",id,e);done.complete(false);gate.completeExceptionally(e);}finally{OFFLINE.remove(id,gate);}});
                } else io.execute(()-> {try{done.complete(save.call());}catch(Exception e){LOG.error("Daily backup failed {}",id,e);done.complete(false);}});
            }
            CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new)).thenRunAsync(()-> {
                try {
                    if(tasks.stream().allMatch(CompletableFuture::join)) {
                        AtomicFiles.write(store.root().resolve("last-daily.txt"),today.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),true);
                        lastDaily=today; LOG.info("Daily inventory backup completed: {} ({} players)",today,ids.size());
                    }
                } catch(Exception e){LOG.error("Cannot persist daily completion marker",e);}
                finally{server.execute(()->dailyRunning=false);}
            },io);
        },e->{dailyRunning=false;LOG.error("Daily discovery failed",e);});
    }
}
