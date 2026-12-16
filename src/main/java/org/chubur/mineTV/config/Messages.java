package org.chubur.mineTV.config;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

/**
 * MiniMessage texts from {@code lang/<language>.yml}. Missing keys fall back to the bundled file of
 * the same language, then to the bundled {@code en_US}. Immutable after loading; a reload creates a
 * new instance.
 */
public final class Messages {

    /** Bundled language files. */
    public static final List<String> BUNDLED = List.of("ru_RU", "en_US");

    private static final MiniMessage MM = MiniMessage.miniMessage();

    /** Key of the mod download link; its click comes from the {@code <download_click>} styling tag. */
    public static final String DOWNLOAD_LINK = "join.download-link";

    /** Pre-fix markup: MiniMessage does not resolve placeholders inside tag arguments. */
    private static final String BROKEN_DOWNLOAD_CLICK = "<click:open_url:'<url>'>";

    private final YamlConfiguration lang;
    private final TagResolver prefix;

    private Messages(YamlConfiguration lang) {
        this.lang = lang;
        this.prefix = TagResolver.resolver(Placeholder.component("prefix", MM.deserialize(raw("prefix"))));
    }

    /**
     * Loads the language files, copying the bundled ones into the data folder on first start.
     *
     * @param plugin   plugin
     * @param language language name, e.g. {@code ru_RU}
     * @param logger   logger
     * @return messages
     */
    public static Messages load(Plugin plugin, String language, Logger logger) {
        for (String name : BUNDLED) {
            File file = new File(plugin.getDataFolder(), "lang/" + name + ".yml");
            if (!file.exists()) {
                plugin.saveResource("lang/" + name + ".yml", false);
            }
        }
        File file = new File(plugin.getDataFolder(), "lang/" + language + ".yml");
        if (!file.exists()) {
            logger.warning("Language file lang/" + language + ".yml not found, using ru_RU");
            file = new File(plugin.getDataFolder(), "lang/ru_RU.yml");
            language = "ru_RU";
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String link = yaml.getString(DOWNLOAD_LINK);
        if (link != null && link.contains(BROKEN_DOWNLOAD_CLICK)) {
            // Copied by an older version: the link would not open. Fall back to the bundled text.
            logger.warning("lang/" + language + ".yml: " + DOWNLOAD_LINK + " uses <click:open_url:'<url>'>, "
                    + "which cannot open the link; using the bundled text. Use <download_click>...</download_click>.");
            yaml.set(DOWNLOAD_LINK, null);
        }
        YamlConfiguration defaults = bundled(plugin, BUNDLED.contains(language) ? language : "en_US");
        YamlConfiguration english = bundled(plugin, "en_US");
        if (defaults != null) {
            if (english != null && defaults != english) {
                defaults.setDefaults(english);
            }
            yaml.setDefaults(defaults);
        }
        return new Messages(yaml);
    }

    private static YamlConfiguration bundled(Plugin plugin, String name) {
        try (InputStream in = plugin.getResource("lang/" + name + ".yml")) {
            if (in == null) {
                return null;
            }
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /**
     * Creates messages from an already loaded language file (defaults set by the caller).
     *
     * @param lang language file
     * @return messages
     */
    public static Messages of(YamlConfiguration lang) {
        return new Messages(lang);
    }

    /**
     * Renders the mod download link. The URL is never inserted into markup: the click is the
     * {@code <download_click>} styling tag and the shown address is the escaped {@code <url>} text.
     *
     * @param url download URL
     * @return component
     */
    public Component downloadLink(String url) {
        TagResolver click;
        try {
            click = Placeholder.styling("download_click", ClickEvent.openUrl(url));
        } catch (IllegalArgumentException e) {
            // Not a valid URI (ConfigLoader warns about it): show the text without a click.
            click = Placeholder.styling("download_click");
        }
        return get(DOWNLOAD_LINK, click, text("url", url));
    }

    /** @return the raw MiniMessage string of a key, or the key itself if missing */
    public String raw(String key) {
        String value = lang.getString(key);
        return value == null ? key : value;
    }

    /** @return whether the key exists */
    public boolean has(String key) {
        return lang.getString(key) != null;
    }

    /**
     * Renders a message.
     *
     * @param key       lang key
     * @param resolvers placeholders
     * @return component
     */
    public Component get(String key, TagResolver... resolvers) {
        return MM.deserialize(raw(key), TagResolver.resolver(prefix, TagResolver.resolver(resolvers)));
    }

    /**
     * Renders a protocol translation key ({@code minetv.denied.*}, {@code minetv.selection.*}) using the
     * {@code reasons} section.
     *
     * @param reasonKey translation key
     * @param resolvers placeholders
     * @return component
     */
    public Component reason(String reasonKey, TagResolver... resolvers) {
        String key = "reasons." + (reasonKey.startsWith("minetv.") ? reasonKey.substring(7) : reasonKey);
        return get(has(key) ? key : "reasons.unknown", resolvers);
    }

    /** @return a text placeholder (escaped) */
    public static TagResolver text(String name, Object value) {
        return Placeholder.unparsed(name, String.valueOf(value));
    }

    /** @return a component placeholder */
    public static TagResolver component(String name, Component value) {
        return Placeholder.component(name, value);
    }

    /** @return a placeholder containing MiniMessage markup (trusted input only) */
    public static TagResolver parsed(String name, String miniMessage) {
        return Placeholder.parsed(name, miniMessage);
    }
}
