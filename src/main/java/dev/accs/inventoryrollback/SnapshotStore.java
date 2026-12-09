package dev.accs.inventoryrollback;

import net.minecraft.nbt.*;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import org.slf4j.Logger;

/** Worker-thread-only storage. A complete snapshot is one atomic, checksummed file. */
public final class SnapshotStore {
    public static final ZoneId ZONE = ZoneId.of("America/Los_Angeles");
    private final Path root;
    private final Config config;
    private final Logger log;
    public record Snapshot(String id, UUID uuid, String name, Instant time, Reason reason, String day, NbtCompound player) {
        public Snapshot { player = player.copy(); }
        @Override public NbtCompound player() { return player.copy(); }
    }
    public SnapshotStore(Path root, Config config, Logger log) { this.root=root; this.config=config; this.log=log; }
    public Path root() { return root; }
    public static byte[] compressed(NbtCompound tag) throws IOException {
        var out = new ByteArrayOutputStream(); NbtIo.writeCompressed(tag, out); return out.toByteArray();
    }
    public static NbtCompound decode(byte[] bytes) throws IOException {
        return NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtSizeTracker.of(64L * 1024 * 1024));
    }
    public static NbtCompound readPlayer(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Playerdata is missing: " + path.getFileName());
        return NbtIo.readCompressed(path, NbtSizeTracker.of(64L * 1024 * 1024));
    }
    static byte[] digest(byte[] b) {
        try { return MessageDigest.getInstance("SHA-256").digest(b); } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    public Snapshot save(UUID uuid, String name, Reason reason, NbtCompound player, String day) throws IOException {
        validateIdentity(player, uuid);
        Instant now = Instant.now(); String id = now.toEpochMilli() + "-" + UUID.randomUUID();
        byte[] payload = compressed(player);
        NbtCompound envelope = new NbtCompound();
        envelope.putInt("format", 1); envelope.putString("id", id); envelope.putUuid("uuid", uuid);
        envelope.putString("name", name); envelope.putLong("timestamp", now.toEpochMilli());
        envelope.putString("reason", reason.name()); envelope.putString("dailyDate", day);
        envelope.putString("minecraft", "1.21.1"); envelope.putByteArray("playerdata", payload); envelope.putByteArray("sha256", digest(payload));
        AtomicFiles.write(path(uuid, id), compressed(envelope), false);
        Snapshot saved = load(uuid, id); // Read back before declaring a safety snapshot durable.
        try { prune(uuid, reason, id); } catch (IOException e) { log.error("Snapshot saved but retention failed for {}", uuid, e); }
        return saved;
    }
    public Snapshot load(UUID uuid, String id) throws IOException {
        NbtCompound n = readPlayer(path(uuid, id));
        try {
            if (n.getInt("format") != 1 || !n.getUuid("uuid").equals(uuid) || !id.equals(n.getString("id"))) throw new IOException("Snapshot identity/version mismatch");
            byte[] bytes = n.getByteArray("playerdata");
            if (!MessageDigest.isEqual(digest(bytes), n.getByteArray("sha256"))) throw new IOException("Snapshot checksum mismatch");
            NbtCompound player = decode(bytes); validateIdentity(player, uuid);
            return new Snapshot(id, uuid, n.getString("name"), Instant.ofEpochMilli(n.getLong("timestamp")), Reason.valueOf(n.getString("reason")), n.getString("dailyDate"), player);
        } catch (RuntimeException e) { throw new IOException("Invalid snapshot " + id, e); }
    }
    private Path path(UUID uuid, String id) throws IOException {
        if (!id.matches("[0-9]{1,20}-[0-9a-fA-F-]{36}")) throw new IOException("Invalid snapshot ID");
        return root.resolve(uuid.toString()).resolve(id + ".nbt");
    }
    public List<Snapshot> list(UUID uuid) throws IOException {
        Path dir = root.resolve(uuid.toString()); if (!Files.exists(dir)) return List.of();
        List<Snapshot> result = new ArrayList<>();
        try (var files = Files.list(dir)) {
            for (Path p : files.filter(p -> p.getFileName().toString().endsWith(".nbt")).toList()) {
                try { String f = p.getFileName().toString(); result.add(load(uuid, f.substring(0, f.length()-4))); }
                catch (Exception e) { log.error("Skipping corrupt snapshot {}: {}", p, e.toString()); }
            }
        }
        result.sort(Comparator.comparing(Snapshot::time).reversed().thenComparing(Snapshot::id)); return result;
    }
    private void prune(UUID uuid, Reason reason, String protectedId) throws IOException {
        int keep = config.retention.get(reason.name())-1;
        for (Snapshot s : list(uuid)) if (s.reason() == reason && !s.id().equals(protectedId) && --keep < 0) Files.delete(path(uuid, s.id()));
    }
    public static void validateIdentity(NbtCompound n, UUID uuid) throws IOException {
        if (!n.containsUuid("UUID") || !n.getUuid("UUID").equals(uuid)) throw new IOException("Playerdata UUID missing or mismatched");
    }
}
