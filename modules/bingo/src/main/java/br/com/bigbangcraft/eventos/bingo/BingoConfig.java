package br.com.bigbangcraft.eventos.bingo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

record BingoConfig(int durationMinutes, Win win, List<Mission> missions, List<String> onWin) {
    enum Win { ALL, LINE }
    enum Kind { CAPTURE_TYPE, CAPTURE_SPECIES, MINE }
    record Mission(Kind kind, String target, int count, String label) {
        Mission {
            if (kind == null || target.isBlank() || label.isBlank() || count < 1)
                throw new IllegalArgumentException("Missão inválida: " + label);
        }
    }

    BingoConfig {
        missions = List.copyOf(missions);
        onWin = List.copyOf(onWin);
        if (durationMinutes < 1 || durationMinutes > 525600 || win == null
                || missions.isEmpty() || missions.size() > 25)
            throw new IllegalArgumentException("Confira duração, vitória e as 1 a 25 missões.");
        int side = (int) Math.sqrt(missions.size());
        if (win == Win.LINE && (side < 2 || side * side != missions.size()))
            throw new IllegalArgumentException("LINE exige 4, 9, 16 ou 25 missões.");
        for (String command : onWin) {
            if (command.isBlank() || command.contains("\n") || command.contains("\r"))
                throw new IllegalArgumentException("Comando de prêmio inválido.");
        }
    }

    static BingoConfig load(Path path) throws IOException {
        var root = yaml(path, "bingo.yml");
        checkKeys(root, "durationMinutes", "win", "missions", "onWin");
        return new BingoConfig((Integer) root.get("durationMinutes"), Win.valueOf((String) root.get("win")),
                missions(root.get("missions")), ((List<?>) root.get("onWin")).stream().map(String.class::cast).toList());
    }

    static Map<?, ?> yaml(Path path, String resource) throws IOException {
        if (Files.notExists(path)) {
            Files.createDirectories(path.getParent());
            try (var defaults = BingoConfig.class.getResourceAsStream("/" + resource)) {
                Files.copy(defaults, path);
            }
        }
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (var reader = Files.newBufferedReader(path)) {
            return new Yaml(new SafeConstructor(options)).load(reader);
        }
    }

    static List<Mission> missions(Object list) {
        return ((List<?>) list).stream().map(entry -> {
                var m = (Map<?, ?>) entry;
                checkKeys(m, "kind", "target", "count", "label");
                return new Mission(Kind.valueOf((String) m.get("kind")), (String) m.get("target"),
                        (Integer) m.get("count"), (String) m.get("label"));
            }).toList();
    }

    static void checkKeys(Map<?, ?> map, String... keys) {
        if (!Set.of(keys).equals(map.keySet()))
            throw new IllegalArgumentException("Campos esperados: " + String.join(", ", keys));
    }

    boolean won(int[] progress) {
        if (win == Win.ALL) return complete(progress, 0, 1, missions.size());
        int n = (int) Math.sqrt(missions.size());
        for (int i = 0; i < n; i++) {
            if (complete(progress, i * n, 1, n) || complete(progress, i, n, n)) return true;
        }
        return complete(progress, 0, n + 1, n) || complete(progress, n - 1, n - 1, n);
    }

    private boolean complete(int[] progress, int start, int step, int length) {
        for (int i = start; length > 0; length--, i += step)
            if (progress[i] < missions.get(i).count()) return false;
        return true;
    }
}
