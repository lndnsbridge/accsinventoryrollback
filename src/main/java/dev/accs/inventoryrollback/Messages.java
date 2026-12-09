package dev.accs.inventoryrollback;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.minecraft.text.Text;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.registry.RegistryWrapper;

public final class Messages {
    private final Config config;
    private final RegistryWrapper.WrapperLookup registries;
    public Messages(Config config, RegistryWrapper.WrapperLookup registries) { this.config=config; this.registries=registries; }
    public Text text(String markup, String detail) {
        var component = MiniMessage.miniMessage().deserialize(config.prefix + markup, Placeholder.unparsed("detail", detail));
        return Text.Serialization.fromJson(GsonComponentSerializer.gson().serialize(component), registries);
    }
    public void send(ServerCommandSource source, String key, String detail) {
        source.sendFeedback(() -> text(config.messages.getOrDefault(key, "<detail>"), detail), false);
    }
}
