package dev.accs.inventoryrollback;

import com.google.gson.*;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;

public final class Config {
    public String prefix = "<gold><bold>ACCS</bold></gold><white><bold>InventoryRollback</bold> | </white>";
    public Map<String, Integer> retention = new LinkedHashMap<>(Map.of("JOIN", 30, "QUIT", 30, "DEATH", 50, "DAILY", 30, "MANUAL", 30, "PRE_RESTORE", 30));
    public Map<String, String> messages = new LinkedHashMap<>(Map.ofEntries(
        Map.entry("error", "<red><detail></red>"),
        Map.entry("saved", "<green>Backup saved: <detail></green>"),
        Map.entry("restored", "<green>Restore completed: <detail></green>"),
        Map.entry("confirm", "<yellow>Restore replaces the selected section. Run /accsir confirm <detail> within 60 seconds.</yellow>"),
        Map.entry("copied", "<green>Historical item copied to your inventory.</green>"),
        Map.entry("space", "<red>You need an empty main inventory slot for this exact item copy.</red>"),
        Map.entry("denied", "<red>You do not have permission to use ACCSInventoryRollback.</red>")
    ));
    public static Config load(Path path) throws IOException {
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        if (!Files.exists(path)) {
            Config c = new Config(); Files.createDirectories(path.getParent());
            AtomicFiles.write(path, gson.toJson(c).getBytes(java.nio.charset.StandardCharsets.UTF_8), false); return c;
        }
        Config c;
        try { c = gson.fromJson(Files.readString(path), Config.class); }
        catch (RuntimeException e) { throw new IOException("Invalid inventory rollback configuration", e); }
        if (c == null || c.prefix == null || c.retention == null || c.messages == null) throw new IOException("Incomplete config");
        Config defaults = new Config(); defaults.messages.forEach(c.messages::putIfAbsent);
        for (Reason r : Reason.values()) {
            int n = c.retention.getOrDefault(r.name(), defaults.retention.get(r.name()));
            if (n < 1 || n > 100000) throw new IOException("Retention must be 1..100000: " + r);
            c.retention.put(r.name(), n);
        }
        return c;
    }
}
