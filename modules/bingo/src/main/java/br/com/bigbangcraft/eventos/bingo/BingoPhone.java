package br.com.bigbangcraft.eventos.bingo;

import java.lang.reflect.InvocationTargetException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Optional bridge. Arena operations stay in BingoModule and the original menu is the fallback. */
final class BingoPhone {
    private static final Logger LOGGER = LoggerFactory.getLogger("bigbangeventos-bingo");
    private static final String MENUS = "com.pedrodalben.bigminecraftaddons.phone.PhoneMenus";
    private BingoPhone() {}

    static boolean open(ServerPlayer player, int columns, String status, String rule,
                        List<Map<String, String>> cells, String actionLabel, Runnable action,
                        BooleanSupplier valid) {
        if (!FabricLoader.getInstance().isModLoaded("bigminecraftaddons")) return false;
        final java.lang.reflect.Method open;
        try {
            open = Class.forName(MENUS).getMethod("openGridSimple", ServerPlayer.class, String.class, int.class,
                    Map.class, List.class, Map.class, BooleanSupplier.class);
        } catch (ReflectiveOperationException | LinkageError error) {
            return false;
        }
        var values = new LinkedHashMap<String, String>();
        values.put(status, rule);
        var actions = new LinkedHashMap<String, Runnable>();
        if (action != null) actions.put(actionLabel, action);
        try {
            return Boolean.TRUE.equals(open.invoke(null, player, "Bingo", columns, values, cells, actions, valid));
        } catch (IllegalAccessException | InvocationTargetException | LinkageError error) {
            // The invocation could already have sent a page; do not overlay another one.
            LOGGER.error("Não foi possível abrir a cartela no celular.", error);
            player.sendSystemMessage(Component.literal("Não foi possível abrir a cartela do bingo."));
            return true;
        }
    }

    static void close(ServerPlayer player) {
        try {
            Class.forName(MENUS).getMethod("dismiss", ServerPlayer.class).invoke(null, player);
        } catch (ReflectiveOperationException | LinkageError error) {
            LOGGER.debug("Não foi possível fechar a cartela do celular.", error);
        }
    }
}
