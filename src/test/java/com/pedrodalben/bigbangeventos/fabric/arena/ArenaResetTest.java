package com.pedrodalben.bigbangeventos.fabric.arena;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ArenaResetTest {
    @TempDir Path dir;

    @Test void coversAllChunksOfTheArenaExactlyOnce() {
        var chunks = new HashSet<String>();
        var layout = new ArenaReset.Layout(-16, -16, 15, 15, (level, chunk) -> 0);
        for (int i = 0; i < layout.total(); i++)
            assertTrue(chunks.add(layout.x(i) + "," + layout.z(i)));
        for (int x = -250 >> 4; x <= 249 >> 4; x++)
            for (int z = -250 >> 4; z <= 249 >> 4; z++)
                assertTrue(chunks.remove(x + "," + z));
        assertTrue(chunks.isEmpty());
    }

    @Test void interruptionKeepsRecoveryMarkerAndNeverReplacesIt() throws IOException {
        var state = Files.writeString(dir.resolve("bigbang-bingo.json"), "first");
        ArenaReset.endRound(state);
        assertFalse(Files.exists(state));
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var reset = new ArenaReset(net.minecraft.world.level.Level.NETHER, new ArenaReset.Layout(0, 0, 0, 0, (level, chunk) -> 0), entity -> {});
        reset.begin(state);
        assertTrue(reset.active());
        reset.stop(null);
        assertFalse(reset.active());
        assertEquals("first", Files.readString(ArenaReset.marker(state)));
        Files.writeString(state, "second");
        assertThrows(IOException.class, () -> ArenaReset.endRound(state));
        assertEquals("first", Files.readString(ArenaReset.marker(state)));
        assertEquals("second", Files.readString(state));
    }
}
