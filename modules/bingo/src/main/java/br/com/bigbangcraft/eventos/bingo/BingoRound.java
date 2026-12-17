package br.com.bigbangcraft.eventos.bingo;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

record BingoRound(BingoConfig config, long end, Map<UUID, int[]> cards, ArenaRules rules) {
    private static final Gson JSON = new Gson();

    BingoRound {
        for (var card : cards.values()) {
            if (card.length != config.missions().size()) throw new IllegalArgumentException("Cartela inválida");
        }
    }

    static BingoRound start(BingoConfig config, long now) {
        return new BingoRound(config, now + config.durationMinutes() * 60000L, new HashMap<>(), null);
    }

    static BingoRound read(Path file) throws IOException {
        if (Files.notExists(file)) return null;
        try (var reader = Files.newBufferedReader(file)) {
            return java.util.Objects.requireNonNull(JSON.fromJson(reader, BingoRound.class));
        }
    }

    void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, JSON.toJson(this));
        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    boolean join(UUID id, Path file) throws IOException {
        if (cards.containsKey(id)) return false;
        commit(id, new int[config.missions().size()], file);
        return true;
    }

    boolean advance(UUID id, Predicate<BingoConfig.Mission> matches, Path file) throws IOException {
        var card = cards.get(id);
        if (card == null || config.won(card)) return false;
        int[] next = null;
        for (int i = 0; i < card.length; i++) {
            var mission = config.missions().get(i);
            if (card[i] < mission.count() && matches.test(mission)) {
                if (next == null) next = card.clone();
                next[i]++;
            }
        }
        if (next == null) return false;
        commit(id, next, file);
        return true;
    }

    private void commit(UUID id, int[] next, Path file) throws IOException {
        var previous = cards.put(id, next);
        try {
            save(file);
        } catch (IOException | RuntimeException error) {
            if (previous == null) cards.remove(id);
            else cards.put(id, previous);
            throw error;
        }
    }
}
