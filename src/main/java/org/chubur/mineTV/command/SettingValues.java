package org.chubur.mineTV.command;

import java.util.List;
import java.util.Locale;

/** Validates and normalizes {@code ClientSetting} values typed in commands (PROTOCOL.md §10.2). */
public final class SettingValues {

    /** Arguments of {@code /mtv rotate}. */
    public static final List<String> ROTATIONS = List.of("0", "90", "180", "270");

    private SettingValues() {
    }

    /**
     * {@code /mtv rotate} argument: 0, 90, 180 or 270 degrees clockwise.
     *
     * @param degrees typed value
     * @return quarter turns 0..3, or {@code null} if it is not one of the four values
     */
    public static Integer rotation(String degrees) {
        int index = ROTATIONS.indexOf(degrees.trim());
        return index < 0 ? null : index;
    }

    /**
     * {@code /mtv rotate} without an argument: one quarter turn clockwise.
     *
     * @param current current rotation 0..3
     * @return the next rotation 0..3
     */
    public static int nextRotation(int current) {
        return Math.floorMod(current + 1, 4);
    }

    /**
     * {@code QUALITY}: {@code "auto"}, {@code "<height>p"} or {@code "<height>p<fps>"}.
     *
     * @param value typed value
     * @return the lowercase value, or {@code null} if it is not valid
     */
    public static String quality(String value) {
        String s = value.toLowerCase(Locale.ROOT);
        return s.equals("auto") || s.matches("[0-9]{3,4}p([0-9]{2,3})?") ? s : null;
    }

    /**
     * {@code SUBTITLES} / {@code AUDIO_TRACK}: the keyword ({@code "off"} / {@code "default"}) or a
     * lowercase BCP-47 language code.
     *
     * @param value   typed value
     * @param keyword the key's keyword
     * @return the lowercase value, or {@code null} if it is not valid
     */
    public static String language(String value, String keyword) {
        String s = value.toLowerCase(Locale.ROOT);
        return s.equals(keyword) || s.matches("[a-z]{2,3}(-[a-z0-9]{2,8})?") ? s : null;
    }
}
