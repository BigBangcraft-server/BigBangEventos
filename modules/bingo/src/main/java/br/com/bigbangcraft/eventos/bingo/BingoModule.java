package br.com.bigbangcraft.eventos.bingo;

import com.pedrodalben.bigbangeventos.fabric.arena.EventMenu;

import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.pokemon.PokemonSpecies;
import com.cobblemon.mod.common.api.types.ElementalTypes;
import java.io.IOException;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;

import static com.pedrodalben.bigbangeventos.fabric.BigBangEventosMod.LOGGER;

final class BingoModule {
    private final BingoArena arena = new BingoArena();
    private MinecraftServer server;
    private Path configFile;
    private Path state;
    private BingoRound round;

    void register() {
        arena.register();
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
                dispatcher.register(Commands.literal("bingo")
                        .executes(ctx -> command(ctx.getSource(), "status"))
                        .then(Commands.literal("entrar").executes(ctx -> command(ctx.getSource(), "entrar")))
                        .then(Commands.literal("sair").executes(ctx -> command(ctx.getSource(), "sair")))
                        .then(Commands.literal("modelos").requires(s -> s.hasPermission(2))
                                .executes(ctx -> command(ctx.getSource(), "modelos")))
                        .then(Commands.literal("iniciar").requires(s -> s.hasPermission(2))
                                .executes(ctx -> command(ctx.getSource(), "iniciar"))
                                .then(Commands.argument("modelo", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            try {
                                                for (var key : ArenaRules.models(configFile.getParent()).keySet())
                                                    builder.suggest(key.toString());
                                            } catch (IOException | RuntimeException error) {
                                                LOGGER.warn("Modelos indisponíveis", error);
                                            }
                                            return builder.suggest("padrao").buildFuture();
                                        })
                                        .executes(ctx -> command(ctx.getSource(), "iniciar",
                                                StringArgumentType.getString(ctx, "modelo")))))
                        .then(Commands.literal("cancelar").requires(s -> s.hasPermission(2))
                                .executes(ctx -> command(ctx.getSource(), "cancelar")))));
        CobblemonEvents.POKEMON_CAPTURED.subscribe(event -> {
            var pokemon = event.getPokemon();
            advance(event.getPlayer(), mission -> switch (mission.kind()) {
                case CAPTURE_TYPE -> {
                    for (var type : pokemon.getTypes())
                        if (type.getName().equalsIgnoreCase(mission.target())) yield true;
                    yield false;
                }
                case CAPTURE_SPECIES -> pokemon.getSpecies().getResourceIdentifier().toString().equals(mission.target());
                case MINE -> false;
            });
        });
        PlayerBlockBreakEvents.AFTER.register((world, actor, pos, block, entity) -> {
            if (!(actor instanceof ServerPlayer player) || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL
                    || !player.hasCorrectToolForDrops(block)) return;
            advance(player, mission -> {
                if (mission.kind() != BingoConfig.Kind.MINE) return false;
                String id = BuiltInRegistries.BLOCK.getKey(block.getBlock()).toString();
                if (!mission.target().equals(id) && !(mission.target().equals("minecraft:diamond_ore")
                        && id.equals("minecraft:deepslate_diamond_ore"))) return false;
                var silk = world.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                        .getHolderOrThrow(Enchantments.SILK_TOUCH);
                return EnchantmentHelper.getItemEnchantmentLevel(silk, player.getMainHandItem()) == 0;
            });
        });
    }

    void start(MinecraftServer server, Path directory) {
        this.server = server;
        configFile = directory.resolve("bingo.yml");
        state = server.getWorldPath(LevelResource.ROOT).resolve("data/bigbang-bingo.json");
        arena.start(server, state);
        try {
            Files.createDirectories(directory);
            var legacy = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()
                    .resolve("bigbangeventos/modules/bigbangcobbleevents");
            for (var name : java.util.List.of("bingo.yml", "arena.yml", "modelos.yml")) {
                if (Files.isRegularFile(legacy.resolve(name)) && Files.notExists(directory.resolve(name)))
                    Files.copy(legacy.resolve(name), directory.resolve(name));
            }
            var saved = arena.resetting() ? null : BingoRound.read(state);
            if (saved != null) {
                if (saved.rules() == null) saved = new BingoRound(saved.config(), saved.end(),
                        saved.cards(), ArenaRules.load(directory));
                arena.configure(saved);
                round = saved;
            }
            ArenaRules.load(directory);
            ArenaRules.models(directory);
            if (Files.notExists(configFile)) BingoConfig.load(configFile);
            tick();
        } catch (IOException | RuntimeException error) {
            LOGGER.error("Falha ao abrir o bingo. Confira {}", state, error);
        }
    }

    void stop() {
        arena.stop();
        round = null;
        server = null;
    }

    void tick() {
        arena.tick(round);
        if (round != null && round.end() <= System.currentTimeMillis()) {
            try {
                finish("Tempo do bingo esgotado.");
            } catch (IOException error) {
                LOGGER.error("Falha ao encerrar bingo", error);
            }
        }
    }

    private void finish(String message) throws IOException {
        arena.endRound(state);
        round = null;
        broadcast(message);
    }

    private void broadcast(String message) {
        server.getPlayerList().broadcastSystemMessage(Component.literal(message), false);
    }

    private BingoConfig load(ArenaRules rules, String name) throws IOException {
        var config = rules.select(configFile.getParent(), name);
        for (var mission : config.missions()) {
            String target = mission.target();
            boolean valid = switch (mission.kind()) {
                case CAPTURE_TYPE -> ElementalTypes.get(target) != null;
                case CAPTURE_SPECIES -> PokemonSpecies.getByIdentifier(ResourceLocation.parse(target)) != null;
                case MINE -> BingoTerrain.supports(BuiltInRegistries.BLOCK.get(ResourceLocation.parse(target)));
            };
            if (!valid || (mission.kind() != BingoConfig.Kind.CAPTURE_TYPE && !target.contains(":")))
                throw new IllegalArgumentException("Alvo inválido: " + target);
        }
        return config;
    }

    private int command(CommandSourceStack source, String action) {
        return command(source, action, null);
    }

    private int command(CommandSourceStack source, String action, String name) {
        try {
            if (action.equals("sair"))
                return source.getPlayer() != null && arena.leave(source.getPlayer()) ? 1 : fail(source, "Você não está na arena.");
            if (action.equals("modelos")) {
                String models = "padrao, " + String.join(", ", ArenaRules.models(configFile.getParent())
                        .keySet().stream().map(Object::toString).toList());
                source.sendSuccess(() -> Component.literal(models), false);
                return 1;
            }
            if (arena.resetting()) {
                if (action.equals("status")) {
                    source.sendSuccess(() -> Component.literal(arena.resetStatus()), false);
                    return 1;
                }
                return fail(source, arena.resetStatus());
            }
            if (action.equals("iniciar")) {
                if (round != null || Files.exists(state)) return fail(source, "Já existe uma rodada ou um diário pendente.");
                var rules = ArenaRules.load(configFile.getParent());
                var chosen = load(rules, name);
                var next = new BingoRound(chosen, System.currentTimeMillis() + chosen.durationMinutes() * 60000L,
                        new java.util.HashMap<>(), rules);
                arena.configure(next);
                next.save(state);
                round = next;
                server.getPlayerList().broadcastSystemMessage(Component.literal("Bingo iniciado! ")
                        .append(Component.literal("§e§n[Abrir cartela]").withStyle(style ->
                                style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/bingo")))), false);
                return 1;
            }
            if (round == null || round.end() <= System.currentTimeMillis()) return fail(source, "Nenhum bingo ativo.");
            if (action.equals("cancelar")) {
                finish("Bingo cancelado.");
                return 1;
            }
            var player = source.getPlayer();
            if (action.equals("entrar")) {
                if (player == null) return fail(source, "Apenas jogadores podem entrar.");
                if (arena.contains(player)) return fail(source, "Você já está no bingo.");
                var old = round.cards().get(player.getUUID());
                if (old != null && round.config().won(old)) return fail(source, "Bingo já concluído.");
                arena.enter(player, round.rules());
                try {
                    round.join(player.getUUID(), state);
                } catch (Exception failure) {
                    arena.leave(player);
                    throw failure;
                }
                player.sendSystemMessage(Component.literal("Inscrição no bingo confirmada. /bingo sair para voltar."));
                return 1;
            }
            int[] card = player == null ? null : round.cards().get(player.getUUID());
            if (player == null) source.sendSuccess(() -> Component.literal(board(null)), false);
            else openMenu(player, card);
            return 1;
        } catch (IllegalArgumentException error) {
            return fail(source, "Bingo • " + error.getMessage());
        } catch (IOException | RuntimeException error) {
            LOGGER.error("Falha no bingo: {}", action, error);
            return fail(source, "Falha no bingo. Confira bingo.yml e o log do servidor.");
        }
    }

    private void openMenu(ServerPlayer player, int[] card) {
        var current = round;
        var config = current.config();
        boolean won = card != null && config.won(card);
        var menu = new EventMenu(player, "bigbangcobbleevents:bingo", "Bingo", () ->
                current == round && current.end() > System.currentTimeMillis());
        boolean line = config.win() == BingoConfig.Win.LINE;
        int size = config.missions().size();
        int width = line ? (int) Math.sqrt(size) : Math.min(5, size);
        long minutes = (current.end() - System.currentTimeMillis() + 59999) / 60000;
        String status = won ? "Bingo concluído!" : "Tempo • " + minutes + " min";
        String rule = line ? "Feche uma linha, coluna ou diagonal" : "Complete todas as missões";
        menu.card(3, won ? Items.NETHER_STAR : Items.CLOCK, status, null, Component.literal(rule));
        String actionLabel = null;
        Runnable phoneAction = null;
        if (arena.contains(player)) {
            menu.card(5, Items.OAK_DOOR, "Sair da arena", () -> command(player.createCommandSourceStack(), "sair"),
                    Component.literal("Recuperar inventário original"));
            actionLabel = "Sair da arena";
            phoneAction = () -> {
                if (command(player.createCommandSourceStack(), "sair") == 1) BingoPhone.close(player);
            };
        } else if (!won) {
            menu.card(5, Items.EMERALD, card == null ? "Entrar no bingo" : "Voltar ao bingo",
                    () -> command(player.createCommandSourceStack(), "entrar"), Component.literal("Kit temporário na arena"));
            actionLabel = card == null ? "Entrar no bingo" : "Voltar ao bingo";
            phoneAction = () -> {
                if (command(player.createCommandSourceStack(), "entrar") == 1) BingoPhone.close(player);
            };
        }
        var cells = new java.util.ArrayList<java.util.Map<String, String>>();
        for (int i = 0; i < size; i++) {
            var mission = config.missions().get(i);
            int count = card == null ? 0 : card[i];
            boolean done = count == mission.count();
            var icon = switch (mission.kind()) {
                case CAPTURE_TYPE -> mission.target().equals("water") ? Items.WATER_BUCKET : Items.SPYGLASS;
                case CAPTURE_SPECIES -> Items.COMPASS;
                case MINE -> BuiltInRegistries.BLOCK.get(ResourceLocation.parse(mission.target())).asItem();
            };
            int slot = 9 + i / width * 9 + (9 - width) / 2 + i % width;
            String prefix = line ? "" + (char) ('A' + i / width) + (i % width + 1) + " • " : "";
            var shownIcon = done ? Items.LIME_DYE : icon == Items.AIR ? Items.IRON_PICKAXE : icon;
            menu.card(slot, shownIcon,
                    prefix + mission.label(), null, Component.literal((done ? "§aConcluída" : "§eProgresso")
                            + " • " + count + "/" + mission.count()));
            cells.add(java.util.Map.of("label", prefix + mission.label(), "value", count + "/" + mission.count(),
                    "icon", BuiltInRegistries.ITEM.getKey(shownIcon).toString()));
        }
        if (BingoPhone.open(player, width, status, rule, cells, actionLabel, phoneAction,
                () -> current == round && current.end() > System.currentTimeMillis())) return;
        menu.open();
    }

    private int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private String board(int[] card) {
        var config = round.config();
        boolean line = config.win() == BingoConfig.Win.LINE;
        var text = new StringBuilder("§6Bingo §f• ").append(line ? "Linha, coluna ou diagonal" : "Cartela completa")
                .append(" • ").append((round.end() - System.currentTimeMillis() + 59999) / 60000).append(" min");
        int n = (int) Math.sqrt(config.missions().size());
        for (int i = 0; i < config.missions().size(); i++) {
            var m = config.missions().get(i);
            int count = card == null ? 0 : card[i];
            text.append("\n").append(count == m.count() ? "§a✓ " : "§7○ ");
            if (line) text.append((char) ('A' + i / n)).append(i % n + 1).append(" ");
            text.append(m.label()).append(" [").append(count).append("/").append(m.count()).append("]");
        }
        if (card == null) text.append("\n§eUse /bingo entrar");
        else if (config.won(card)) text.append("\n§aBingo concluído!");
        return text.toString();
    }

    private void advance(ServerPlayer player, Predicate<BingoConfig.Mission> matches) {
        var current = round;
        if (!arena.contains(player) || player.level().dimension() != BingoTerrain.KEY
                || current == null || current.end() <= System.currentTimeMillis()) return;
        try {
            if (!current.advance(player.getUUID(), matches, state)) return;
        } catch (IOException error) {
            LOGGER.error("Não foi possível salvar o bingo de {}", player.getUUID(), error);
            player.sendSystemMessage(Component.literal("Bingo: não foi possível salvar o progresso."));
            return;
        }
        var card = current.cards().get(player.getUUID());
        player.sendSystemMessage(Component.literal(board(card)));
        if (!current.config().won(card)) return;
        if (!arena.leave(player)) {
            LOGGER.error("Vitória de {} com recuperação pendente. Conferir prêmios.", player.getUUID());
            return;
        }
        String name = player.getGameProfile().getName();
        broadcast(name + " completou o bingo!");
        for (String command : current.config().onWin()) {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                    command.replace("%player%", name));
        }
    }
}
