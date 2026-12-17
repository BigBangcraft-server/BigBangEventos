package br.com.bigbangcraft.eventos.bingo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BingoTest {
    @TempDir Path dir;

    @Test void restoresIndependentCardsAndNeverPaysTwice() throws Exception {
        var config = BingoConfig.load(dir.resolve("bingo.yml"));
        var file = dir.resolve("state.json");
        var round = BingoRound.start(config, 1000);
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        assertFalse(round.advance(a, m -> true, file));
        assertTrue(round.join(a, file));
        assertTrue(round.join(b, file));
        for (int i = 0; i < 5; i++)
            assertTrue(round.advance(a, m -> m.target().equals("water"), file));
        round = BingoRound.read(file);
        assertEquals(3601000, round.end());
        assertFalse(round.join(a, file));
        assertFalse(round.advance(a, m -> m.target().equals("water"), file));
        assertArrayEquals(new int[]{5,0,0}, round.cards().get(a));
        assertArrayEquals(new int[3], round.cards().get(b));
        assertTrue(round.advance(a, m -> true, file));
        round = BingoRound.read(file);
        assertTrue(config.won(round.cards().get(a)));
        assertFalse(round.advance(a, m -> true, file));
    }

    @Test void failedSaveDoesNotGrantVictory() throws Exception {
        var round = BingoRound.start(BingoConfig.load(dir.resolve("bingo.yml")), 0);
        var id = UUID.randomUUID();
        var state = dir.resolve("state");
        round.join(id, state);
        assertThrows(IOException.class, () -> round.advance(id, m -> true, state.resolve("invalid")));
        assertArrayEquals(new int[3], round.cards().get(id));
    }

    @Test void checksRowsColumnsAndBothDiagonals() throws Exception {
        var defaults = BingoConfig.load(dir.resolve("bingo.yml"));
        var config = new BingoConfig(10, BingoConfig.Win.LINE,
                Collections.nCopies(9, defaults.missions().get(1)), List.of());
        assertTrue(config.won(new int[]{0,0,0,1,1,1,0,0,0}));
        assertTrue(config.won(new int[]{0,1,0,0,1,0,0,1,0}));
        assertTrue(config.won(new int[]{1,0,0,0,1,0,0,0,1}));
        assertTrue(config.won(new int[]{0,0,1,0,1,0,1,0,0}));
        assertFalse(config.won(new int[]{1,0,0,0,1,0,0,1,0}));
        assertThrows(IllegalArgumentException.class, () ->
                new BingoConfig(10, BingoConfig.Win.LINE, defaults.missions(), List.of()));
    }

    @Test void rejectsUnknownFieldsAndInvalidCounts() throws Exception {
        var file = dir.resolve("bingo.yml");
        BingoConfig.load(file);
        String yaml = Files.readString(file);
        Files.writeString(file, yaml.replace("count: 5", "count: 0"));
        assertThrows(IllegalArgumentException.class, () -> BingoConfig.load(file));
        Files.writeString(file, yaml + "typo: 42\n");
        assertThrows(IllegalArgumentException.class, () -> BingoConfig.load(file));
    }
}
