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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MessagesTest {

    /**
     * A valid URI whose quote would close a quoted tag argument and whose {@code <url>} looks like a
     * placeholder: proves the address is never parsed as markup.
     */
    private static final String URL = "https://example.com/it's/<url>?a=1&b=2".replace("<url>", "%3Curl%3E");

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

    @ParameterizedTest
    @MethodSource("org.chubur.mineTV.unit.TranslationsTest#languages")
    void downloadLinkOpensTheRealUrl(String language) throws Exception {
        Messages messages = Messages.of(bundled(language));
        // Round-trip through JSON, as the component reaches the client.
        GsonComponentSerializer gson = GsonComponentSerializer.gson();
        Component link = gson.deserialize(gson.serialize(messages.downloadLink(URL)));

        List<Component> all = new ArrayList<>();
        collect(link, all);
        List<Component> clickable = all.stream().filter(c -> c.clickEvent() != null).toList();
        assertTrue(!clickable.isEmpty(), "some component carries the click");
        for (Component c : clickable) {
            ClickEvent<?> click = c.clickEvent();
            assertNotNull(click);
            assertEquals(ClickEvent.Action.OPEN_URL, click.action());
            assertEquals(URL, ((ClickEvent.Payload.Text) click.payload()).value());
        }
        String visible = PlainTextComponentSerializer.plainText().serialize(link);
        assertTrue(!visible.isBlank() && !visible.contains("download_click"), visible);

        HoverEvent<?> hover = all.stream().map(Component::hoverEvent).filter(h -> h != null).findFirst()
                .orElseThrow();
        assertEquals(HoverEvent.Action.SHOW_TEXT, hover.action());
        assertEquals(URL, PlainTextComponentSerializer.plainText().serialize((Component) hover.value()),
                "hover shows the escaped address");
    }

    @ParameterizedTest
    @MethodSource("org.chubur.mineTV.unit.TranslationsTest#languages")
    void invalidUrlRendersWithoutClick(String language) throws Exception {
        Component link = Messages.of(bundled(language)).downloadLink("https://example.com/<bad>");
        List<Component> all = new ArrayList<>();
        collect(link, all);
        assertTrue(all.stream().allMatch(c -> c.clickEvent() == null));
        assertTrue(!PlainTextComponentSerializer.plainText().serialize(link).isBlank());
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
