package org.chubur.mineTV.unit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.config.PluginConfig;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MessagesTest {

    private static YamlConfiguration bundled(String language) throws Exception {
        try (InputStream in = MessagesTest.class.getResourceAsStream("/lang/" + language + ".yml")) {
            assertNotNull(in, language);
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    private static void collect(Component c, List<Component> out) {
        out.add(c);
        for (Component child : c.children()) {
            collect(child, out);
        }
    }

    /** The message for players without the mod (and for outdated mods) links to the mod page. */
    @ParameterizedTest
    @MethodSource("org.chubur.mineTV.unit.TranslationsTest#languages")
    void joinMessagesLinkToTheModPage(String language) throws Exception {
        Messages messages = Messages.of(bundled(language));
        Component link = messages.downloadLink();
        assertLinksToModPage(messages.get("join.no-mod", Messages.component("download_link", link)), language);
        assertLinksToModPage(messages.get("join.outdated", Messages.text("client", 1), Messages.text("server", 2),
                Messages.component("download_link", link)), language);
    }

    private static void assertLinksToModPage(Component message, String language) {
        // Round-trip through JSON, as the component reaches the client.
        GsonComponentSerializer gson = GsonComponentSerializer.gson();
        Component received = gson.deserialize(gson.serialize(message));

        List<Component> all = new ArrayList<>();
        collect(received, all);
        List<Component> clickable = all.stream().filter(c -> c.clickEvent() != null).toList();
        assertTrue(!clickable.isEmpty(), language + ": some component carries the click");
        for (Component c : clickable) {
            ClickEvent<?> click = c.clickEvent();
            assertNotNull(click);
            assertEquals(ClickEvent.Action.OPEN_URL, click.action(), language);
            assertEquals(PluginConfig.MOD_DOWNLOAD_URL, ((ClickEvent.Payload.Text) click.payload()).value(), language);
            assertTrue(!PlainTextComponentSerializer.plainText().serialize(c).isBlank(), language + ": link text");
        }
        String visible = PlainTextComponentSerializer.plainText().serialize(received);
        assertTrue(!visible.contains("download_click") && !visible.contains("<url>")
                && !visible.contains("<download_link>"), language + ": " + visible);

        HoverEvent<?> hover = all.stream().map(Component::hoverEvent).filter(h -> h != null).findFirst()
                .orElseThrow();
        assertEquals(HoverEvent.Action.SHOW_TEXT, hover.action());
        assertEquals(PluginConfig.MOD_DOWNLOAD_URL,
                PlainTextComponentSerializer.plainText().serialize((Component) hover.value()), language);
    }

    /**
     * MiniMessage does not resolve placeholders inside the arguments of {@code click} / {@code insert}
     * tags, so no message may put one there.
     */
    @ParameterizedTest
    @MethodSource("org.chubur.mineTV.unit.TranslationsTest#languages")
    void noPlaceholdersInsideTagArguments(String language) throws Exception {
        YamlConfiguration yaml = bundled(language);
        Pattern argTag = Pattern.compile("<(click|insert|insertion):([^>]*)>");
        List<String> offenders = new ArrayList<>();
        for (String key : yaml.getKeys(true)) {
            String value = yaml.getString(key);
            if (value == null || yaml.isConfigurationSection(key)) {
                continue;
            }
            Matcher m = argTag.matcher(value);
            while (m.find()) {
                if (m.group(2).contains("<")) {
                    offenders.add(key + ": " + m.group());
                }
            }
        }
        assertTrue(offenders.isEmpty(), offenders.toString());
    }
}
