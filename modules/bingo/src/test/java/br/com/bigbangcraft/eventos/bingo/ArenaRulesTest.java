package br.com.bigbangcraft.eventos.bingo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ArenaRulesTest {
    @TempDir Path directory;

    @Test void everyTemplateIsDistinctAndSelectable() throws Exception {
        var rules = ArenaRules.load(directory);
        assertFalse(rules.allowLegendaries());
        assertEquals(75, rules.targetPercent());
        var templates = ArenaRules.models(directory);
        var cards = new HashSet<BingoConfig>();
        for (var id : templates.keySet()) {
            var config = rules.select(directory, id.toString());
            assertTrue(cards.add(config), id.toString());
            assertTrue(config.missions().size() >= 3);
        }
        assertEquals(30, cards.size());
        assertThrows(IllegalArgumentException.class, () -> rules.select(directory, "missing"));
    }

    @Test void rejectsKitOverlapAndInvalidProbability() throws Exception {
        ArenaRules.load(directory);
        var path = directory.resolve("arena.yml");
        var data = Files.readString(path);
        Files.writeString(path, data.replace("slot: 2,", "slot: 1,"));
        assertThrows(IllegalArgumentException.class, () -> ArenaRules.load(directory));
        Files.writeString(path, data.replace("targetPercent: 75", "targetPercent: 101"));
        assertThrows(IllegalArgumentException.class, () -> ArenaRules.load(directory));
    }

    @Test void activeRoundKeepsKitAndSpawnRules() throws Exception {
        var rules = ArenaRules.load(directory);
        var file = directory.resolve("state");
        var round = new BingoRound(rules.select(directory, "mare"), 9000, new java.util.HashMap<>(), rules);
        var player = UUID.randomUUID();
        round.join(player, file);
        round.advance(player, mission -> mission.target().equals("water"), file);
        var saved = BingoRound.read(file);
        assertEquals(rules, saved.rules());
        assertEquals(1, saved.cards().get(player)[1]);
        assertFalse(saved.join(player, file));
    }
}
