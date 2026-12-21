package org.chubur.mineTV.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * MiniMessage texts of one language, from {@code lang/<language>.yml}. Missing keys fall back to the
 * bundled file of the same language, then to the bundled {@code en_US} (set up by
 * {@link Translations}). Immutable after loading; a reload creates a new instance.
 */
public final class Messages {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    /** Key of the mod download link; its click comes from the {@code <download_click>} styling tag. */
    public static final String DOWNLOAD_LINK = "join.download-link";

    /** Pre-fix markup: MiniMessage does not resolve placeholders inside tag arguments. */
    static final String BROKEN_DOWNLOAD_CLICK = "<click:open_url:'<url>'>";

    private final YamlConfiguration lang;
    private final TagResolver prefix;

    private Messages(YamlConfiguration lang) {
        this.lang = lang;
        this.prefix = TagResolver.resolver(Placeholder.component("prefix", MM.deserialize(raw("prefix"))));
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
     * Renders the link to the mod page ({@link PluginConfig#MOD_DOWNLOAD_URL}). The URL is never
     * inserted into markup: the click is the {@code <download_click>} styling tag and the shown
     * address is the escaped {@code <url>} text.
     *
     * @return component
     */
    public Component downloadLink() {
        String url = PluginConfig.MOD_DOWNLOAD_URL;
        return get(DOWNLOAD_LINK, Placeholder.styling("download_click", ClickEvent.openUrl(url)), text("url", url));
    }

    /**
     * @param errorKey a {@code minetv.error.*} key a mod reported, or {@code null}
     * @return its {@code playback.reasons} text, or {@code playback.reasons.unknown}
     */
    public Component playbackError(String errorKey) {
        String key = errorKey == null ? null : "playback.reasons." + errorKey.substring(errorKey.lastIndexOf('.') + 1);
        return get(key != null && has(key) ? key : "playback.reasons.unknown");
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
