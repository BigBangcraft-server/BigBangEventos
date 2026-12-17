package br.com.bigbangcraft.eventos.bingo;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

record ArenaRules(String defaultModel, boolean allowLegendaries, int targetPercent, int spawnIntervalSeconds,
                  int nearbyLimit, List<String> ambient, List<KitItem> kit) {
    record KitItem(int slot, String item, int count) {}

    ArenaRules {
        ambient = List.copyOf(ambient);
        kit = List.copyOf(kit);
        if (targetPercent < 0 || targetPercent > 100 || spawnIntervalSeconds < 1 || nearbyLimit < 1
                || nearbyLimit > 40 || ambient.isEmpty()) throw new IllegalArgumentException("Spawn inválido.");
        var slots = new HashSet<Integer>();
        for (var item : kit) {
            if (item.slot < 0 || item.slot > 40 || !slots.add(item.slot) || item.count < 1)
                throw new IllegalArgumentException("Slot ou quantidade inválida: " + item);
        }
    }

    static ArenaRules load(Path dir) throws IOException {
        var data = BingoConfig.yaml(dir.resolve("arena.yml"), "arena.yml");
        BingoConfig.checkKeys(data, "defaultModel", "allowLegendaries", "targetPercent", "spawnIntervalSeconds",
                "nearbyLimit", "ambient", "kit");
        return new ArenaRules((String) data.get("defaultModel"), (boolean) data.get("allowLegendaries"),
                (int) data.get("targetPercent"), (int) data.get("spawnIntervalSeconds"), (int) data.get("nearbyLimit"),
                ((List<?>) data.get("ambient")).stream().map(String.class::cast).toList(),
                ((List<?>) data.get("kit")).stream().map(entry -> {
                    var m = (Map<?, ?>) entry;
                    BingoConfig.checkKeys(m, "item", "count", "slot");
                    return new KitItem((int) m.get("slot"), (String) m.get("item"), (int) m.get("count"));
                }).toList());
    }

    static Map<?, ?> models(Path directory) throws IOException {
        return BingoConfig.yaml(directory.resolve("modelos.yml"), "modelos.yml");
    }

    BingoConfig select(Path directory, String name) throws IOException {
        var base = BingoConfig.load(directory.resolve("bingo.yml"));
        if (name == null) name = defaultModel;
        if ("padrao".equals(name)) return base;
        var entries = models(directory).get(name);
        if (entries == null) throw new IllegalArgumentException("Modelo desconhecido: " + name);
        return new BingoConfig(base.durationMinutes(), base.win(), BingoConfig.missions(entries), base.onWin());
    }
}
