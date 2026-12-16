package org.chubur.mineTV.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.chubur.mineTV.config.Messages;
import org.chubur.mineTV.core.ReasonKeys;
import org.chubur.mineTV.protocol.data.BlockPos;
import org.chubur.mineTV.protocol.packet.S2CPacket;
import org.chubur.mineTV.selection.Selection;
import org.chubur.mineTV.selection.SelectionFeedback;
import org.chubur.mineTV.selection.SelectionManager;
import org.junit.jupiter.api.Test;

/**
 * PROTOCOL.md §10.1 (v2): the mod draws the outline without text, so the server's action bar is the
 * only message about a selection, with details such as the maximum size.
 */
class SelectionFeedbackTest {

    private static final String OVERWORLD = FakeServer.WORLD;

    private static Messages ru() throws Exception {
        try (InputStream in = SelectionFeedbackTest.class.getResourceAsStream("/lang/ru_RU.yml")) {
            assertNotNull(in);
            return Messages.of(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
    }

    private static String line(FakeServer server, Messages m, Selection sel, String expectedProblem) {
        S2CPacket.Selection packet = SelectionManager.packet(sel, server.core().config(), server.core().registry(),
                OVERWORLD);
        assertEquals(expectedProblem, packet.problem(), "problem stays in the packet");
        return PlainTextComponentSerializer.plainText()
                .serialize(SelectionFeedback.actionBar(m, sel, packet, server.core().config()));
    }

    private static Selection sel(String w1, BlockPos p1, String w2, BlockPos p2) {
        Selection s = Selection.EMPTY;
        if (p1 != null) {
            s = s.withPos1(w1, p1);
        }
        if (p2 != null) {
            s = s.withPos2(w2, p2);
        }
        return s;
    }

    @Test
    void tooLargeShowsTheMaximumSize() throws Exception {
        FakeServer server = new FakeServer();
        String text = line(server, ru(), sel(OVERWORLD, new BlockPos(0, 64, 0), OVERWORLD,
                new BlockPos(60, 64, 0)), ReasonKeys.SEL_TOO_LARGE);
        int w = server.core().config().maxWidth();
        int h = server.core().config().maxHeight();
        assertTrue(text.contains(w + "×" + h), text);
    }

    @Test
    void everyProblemGetsOneDetailedLine() throws Exception {
        FakeServer server = new FakeServer();
        FakeClient owner = server.joinModded("Owner", 0, 64, 0);
        server.createWall(owner);
        Messages m = ru();
        String incomplete = line(server, m, sel(OVERWORLD, new BlockPos(0, 64, 0), null, null),
                ReasonKeys.SEL_INCOMPLETE);
        assertTrue(incomplete.contains("/mtv wand"), incomplete);
        String worlds = line(server, m, sel(OVERWORLD, new BlockPos(0, 64, 0), "minecraft:the_nether",
                new BlockPos(3, 64, 0)), ReasonKeys.SEL_DIFFERENT_WORLDS);
        assertTrue(worlds.contains("разных мирах"), worlds);
        String notFlat = line(server, m, sel(OVERWORLD, new BlockPos(100, 64, 100), OVERWORLD,
                new BlockPos(103, 66, 102)), ReasonKeys.SEL_NOT_FLAT);
        assertTrue(notFlat.contains("один блок"), notFlat);
        String overlap = line(server, m, sel(OVERWORLD, new BlockPos(2, 65, 10), OVERWORLD,
                new BlockPos(6, 67, 10)), ReasonKeys.SEL_OVERLAP);
        assertTrue(overlap.contains("пересекается"), overlap);
        for (String text : new String[] {incomplete, worlds, notFlat, overlap}) {
            assertTrue(!text.contains("minetv."), "a translated sentence, not a key: " + text);
        }
    }

    @Test
    void validSelectionShowsItsSize() throws Exception {
        FakeServer server = new FakeServer();
        String text = line(server, ru(), sel(OVERWORLD, new BlockPos(200, 64, 200), OVERWORLD,
                new BlockPos(203, 66, 200)), "");
        assertTrue(text.contains("4×3"), text);
    }
}
