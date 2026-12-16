package org.chubur.mineTV.source;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * YouTube playlist handling for {@code /mtv url} and {@code /mtv queue add}. Playlists are imported
 * through the mod menu, so commands accept single videos only: a link that names a playlist but no
 * video is refused, and a video link that also carries a playlist is reduced to that one video.
 */
public final class YouTubeLinks {

    /** Query parameters that only make sense with a playlist. */
    private static final List<String> PLAYLIST_PARAMS = List.of("list", "index");

    private YouTubeLinks() {
    }

    /**
     * @param url user input
     * @return whether the link is a YouTube playlist without a video ({@code /playlist?list=…}, or
     *         {@code /watch?list=…} without {@code v})
     */
    public static boolean isPlaylistOnly(String url) {
        URI uri = parse(url);
        if (uri == null || !hasParam(uri, "list")) {
            return false;
        }
        String host = host(uri);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath().toLowerCase(Locale.ROOT);
        if (host.equals("youtu.be")) {
            return path.replace("/", "").isEmpty();
        }
        if (!isYouTubeHost(host)) {
            return false;
        }
        if (path.startsWith("/playlist")) {
            return true;
        }
        return path.startsWith("/watch") && !hasParam(uri, "v");
    }

    /**
     * Removes the playlist parameters from a YouTube video link, so {@code watch?v=X&list=Y} becomes
     * {@code watch?v=X}. Other links are returned unchanged.
     *
     * @param url user input
     * @return the link without {@code list} / {@code index}
     */
    public static String withoutPlaylist(String url) {
        URI uri = parse(url);
        if (uri == null || uri.getRawQuery() == null || !hasParam(uri, "list")) {
            return url;
        }
        String host = host(uri);
        if (!isYouTubeHost(host) && !host.equals("youtu.be")) {
            return url;
        }
        List<String> kept = new ArrayList<>();
        for (String pair : uri.getRawQuery().split("&")) {
            if (!pair.isEmpty() && !PLAYLIST_PARAMS.contains(name(pair))) {
                kept.add(pair);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(uri.getScheme()).append("://").append(uri.getRawAuthority());
        if (uri.getRawPath() != null) {
            sb.append(uri.getRawPath());
        }
        if (!kept.isEmpty()) {
            sb.append('?').append(String.join("&", kept));
        }
        if (uri.getRawFragment() != null) {
            sb.append('#').append(uri.getRawFragment());
        }
        return sb.toString();
    }

    private static URI parse(String url) {
        try {
            URI uri = new URI(url.trim());
            return uri.getHost() == null ? null : uri;
        } catch (Exception e) {
            return null;
        }
    }

    private static String host(URI uri) {
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("www.")) {
            return host.substring(4);
        }
        if (host.startsWith("m.")) {
            return host.substring(2);
        }
        return host;
    }

    private static boolean isYouTubeHost(String host) {
        return host.equals("youtube.com") || host.equals("music.youtube.com") || host.equals("youtube-nocookie.com");
    }

    private static String name(String pair) {
        int eq = pair.indexOf('=');
        return (eq < 0 ? pair : pair.substring(0, eq)).toLowerCase(Locale.ROOT);
    }

    /** @return whether the query has the parameter with a non-empty value */
    private static boolean hasParam(URI uri, String param) {
        String query = uri.getRawQuery();
        if (query == null) {
            return false;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && name(pair).equals(param) && eq < pair.length() - 1) {
                return true;
            }
        }
        return false;
    }
}
