package com.diamondcounter;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stat;
import net.minecraft.stats.StatType;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.LevelResource;
import org.joml.Matrix3x2fStack;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public class DiamondCounterClient implements ClientModInitializer {
    public static final String MOD_ID = "diamondcounter";
    public static final int MAX_TRACKED_STATS = 6;

    public enum CountingMode {
        MATCH_MINECRAFT("Match Minecraft"),
        IGNORE_DROPPED("Ignore dropped");

        public final String label;

        CountingMode(String label) {
            this.label = label;
        }

        public CountingMode next() {
            return this == MATCH_MINECRAFT ? IGNORE_DROPPED : MATCH_MINECRAFT;
        }
    }

    public enum AccentColor {
        CYAN("Cyan", 0xFF38BDF8),
        GREEN("Green", 0xFF22C55E),
        GOLD("Gold", 0xFFFACC15),
        RED("Red", 0xFFEF4444),
        PINK("Pink", 0xFFF472B6),
        WHITE("White", 0xFFFFFFFF);

        public final String label;
        public final int argb;

        AccentColor(String label, int argb) {
            this.label = label;
            this.argb = argb;
        }

        public AccentColor next() {
            AccentColor[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public enum BackgroundStyle {
        BLACK("Black", 0xB0090D16),
        DARK_BLUE("Dark Blue", 0xB80A192F),
        DARK_GREEN("Dark Green", 0xB8092418),
        DARK_RED("Dark Red", 0xB8280B10),
        SOLID_BLACK("Solid Black", 0xFF05070C),
        NONE("None", 0x00000000);

        public final String label;
        public final int argb;

        BackgroundStyle(String label, int argb) {
            this.label = label;
            this.argb = argb;
        }

        public BackgroundStyle next() {
            BackgroundStyle[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public enum ScreenPosition {
        TOP_LEFT("Top Left"),
        TOP_RIGHT("Top Right"),
        BOTTOM_LEFT("Bottom Left"),
        BOTTOM_RIGHT("Bottom Right"),
        TOP_CENTER("Top Center"),
        BOTTOM_CENTER("Bottom Center");

        public final String label;

        ScreenPosition(String label) {
            this.label = label;
        }

        public ScreenPosition next() {
            ScreenPosition[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public record StatEntry(String typeKey, String targetKey, String displayName, long goal) {}

    public static class LiveStatView {
        public final StatEntry entry;
        public final long current;
        public final ItemStack icon;

        public LiveStatView(StatEntry entry, long current, ItemStack icon) {
            this.entry = entry;
            this.current = current;
            this.icon = icon;
        }
    }

    private static DiamondCounterClient instance;

    private float hudScale = 1.0f;
    private AccentColor accentColor = AccentColor.CYAN;
    private BackgroundStyle backgroundStyle = BackgroundStyle.BLACK;
    private ScreenPosition screenPosition = ScreenPosition.TOP_LEFT;
    private int nudgeX = 0;
    private int nudgeY = 0;
    private boolean showProgressBar = true;
    private boolean showPercent = true;
    private boolean shortNumbers = false;
    private boolean showIcons = true;
    private boolean showModeLine = true;
    private CountingMode countingMode = CountingMode.MATCH_MINECRAFT;
    private boolean hudVisible = true;

    private final List<StatEntry> trackedStats = new ArrayList<>();
    private final List<LiveStatView> cachedViews = new ArrayList<>();
    private String currentWorldKey = null;
    private Path currentWorldFile = null;
    private int tickCounter = 0;

    private KeyMapping openMenuKey;
    private KeyMapping toggleBarKey;
    private KeyMapping togglePercentKey;
    private KeyMapping toggleShortKey;
    private KeyMapping toggleIconsKey;
    private KeyMapping toggleModeLineKey;
    private KeyMapping cycleModeKey;
    private KeyMapping refreshNowKey;
    private KeyMapping toggleHudKey;
    private KeyMapping scaleUpKey;
    private KeyMapping scaleDownKey;
    private KeyMapping cycleColorKey;
    private KeyMapping cycleBgKey;
    private KeyMapping cyclePosKey;
    private KeyMapping nudgeUpKey;
    private KeyMapping nudgeDownKey;
    private KeyMapping nudgeLeftKey;
    private KeyMapping nudgeRightKey;

    public static DiamondCounterClient get() {
        return instance;
    }

    @Override
    public void onInitializeClient() {
        instance = this;
        loadGlobalConfig();
        registerKeys();
        registerHudLayer();
        registerClientTick();
    }

    private static int keyCode(String name, int fallback) {
        try {
            Field f = InputConstants.class.getField(name);
            Object val = f.get(null);
            if (val instanceof Integer i) return i;
        } catch (Exception ignored) {}
        return fallback;
    }

    private void registerKeys() {
        String category = "key.categories.diamondcounter.stats_hub";
        openMenuKey = createKey("key.diamondcounter.open_menu", keyCode("KEY_O", 79), category);
        toggleBarKey = createKey("key.diamondcounter.toggle_bar", keyCode("KEY_G", 71), category);
        togglePercentKey = createKey("key.diamondcounter.toggle_percent", keyCode("KEY_P", 80), category);
        toggleShortKey = createKey("key.diamondcounter.toggle_short", keyCode("KEY_N", 78), category);
        toggleIconsKey = createKey("key.diamondcounter.toggle_icons", keyCode("KEY_I", 73), category);
        toggleModeLineKey = createKey("key.diamondcounter.toggle_mode_line", keyCode("KEY_J", 74), category);
        cycleModeKey = createKey("key.diamondcounter.cycle_mode", keyCode("KEY_M", 77), category);
        refreshNowKey = createKey("key.diamondcounter.refresh_now", keyCode("KEY_R", 82), category);
        toggleHudKey = createKey("key.diamondcounter.toggle_hud", keyCode("KEY_K", 75), category);
        scaleUpKey = createKey("key.diamondcounter.scale_up", keyCode("KEY_PAGE_UP", 266), category);
        scaleDownKey = createKey("key.diamondcounter.scale_down", keyCode("KEY_PAGE_DOWN", 267), category);
        cycleColorKey = createKey("key.diamondcounter.cycle_color", keyCode("KEY_C", 67), category);
        cycleBgKey = createKey("key.diamondcounter.cycle_bg", keyCode("KEY_B", 66), category);
        cyclePosKey = createKey("key.diamondcounter.cycle_pos", keyCode("KEY_L", 76), category);
        nudgeUpKey = createKey("key.diamondcounter.nudge_up", keyCode("KEY_UP", 265), category);
        nudgeDownKey = createKey("key.diamondcounter.nudge_down", keyCode("KEY_DOWN", 264), category);
        nudgeLeftKey = createKey("key.diamondcounter.nudge_left", keyCode("KEY_LEFT", 263), category);
        nudgeRightKey = createKey("key.diamondcounter.nudge_right", keyCode("KEY_RIGHT", 262), category);
    }

    private static KeyMapping createKey(String name, int keyCode, String categoryKey) {
        try {
            Object type = resolveKeyboardType();
            Object categoryObj = resolveCategory(categoryKey);
            for (Constructor<?> ctor : KeyMapping.class.getConstructors()) {
                Class<?>[] params = ctor.getParameterTypes();
                if (params.length == 4 && params[0] == String.class && params[1] == int.class && categoryObj != null && params[3].isInstance(categoryObj)) {
                    return (KeyMapping) ctor.newInstance(name, keyCode, type, categoryObj);
                }
                if (params.length == 3 && params[0] == String.class && params[1] == int.class && params[2] == String.class) {
                    return (KeyMapping) ctor.newInstance(name, keyCode, categoryKey);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static Object resolveKeyboardType() throws Exception {
        Class<?> typeClass = Class.forName("com.mojang.blaze3d.platform.InputConstants$Type");
        for (String candidate : new String[]{"KEYBOARD", "KEYSYM"}) {
            try {
                Field f = typeClass.getField(candidate);
                return f.get(null);
            } catch (NoSuchFieldException ignored) {}
        }
        Object[] enumConstants = typeClass.getEnumConstants();
        return enumConstants != null && enumConstants.length > 0 ? enumConstants[0] : null;
    }

    private static Object resolveCategory(String categoryKey) {
        try {
            Class<?> catClass = Class.forName("net.minecraft.client.KeyMapping$Category");
            for (Method m : catClass.getMethods()) {
                if (m.getParameterCount() == 1 && m.getParameterTypes()[0] == String.class && Modifier.isStatic(m.getModifiers())) {
                    return m.invoke(null, categoryKey);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void registerHudLayer() {
        try {
            Identifier layerId = Identifier.fromNamespaceAndPath(MOD_ID, "stats_hud");
            String[] callbackClasses = {
                    "net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry",
                    "net.fabricmc.fabric.api.client.rendering.v1.HudLayerRegistrationCallback"
            };
            for (String clsName : callbackClasses) {
                try {
                    Class<?> cls = Class.forName(clsName);
                    Field eventField = cls.getField("EVENT");
                    Object eventObj = eventField.get(null);
                    for (Method regMethod : eventObj.getClass().getMethods()) {
                        if (regMethod.getName().equals("register") && regMethod.getParameterCount() == 1) {
                            Class<?> listenerType = regMethod.getParameterTypes()[0];
                            if (listenerType.isInterface()) {
                                Object listenerProxy = Proxy.newProxyInstance(
                                        listenerType.getClassLoader(),
                                        new Class<?>[]{listenerType},
                                        (obj, method, args) -> {
                                            if (args != null && args.length >= 1 && args[0] != null) {
                                                attachToHudRegistry(args[0], layerId);
                                            }
                                            return null;
                                        }
                                );
                                regMethod.invoke(eventObj, listenerProxy);
                                return;
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }

    private void attachToHudRegistry(Object registry, Identifier layerId) {
        for (Method m : registry.getClass().getMethods()) {
            String name = m.getName();
            if ((name.equals("add") || name.equals("attach") || name.equals("addLayer") || name.equals("attachElement")) && m.getParameterCount() == 2) {
                Class<?> secondParam = m.getParameterTypes()[1];
                if (secondParam.isInterface()) {
                    Object proxy = Proxy.newProxyInstance(
                            secondParam.getClassLoader(),
                            new Class<?>[]{secondParam},
                            (obj, method, args) -> {
                                if (args != null) {
                                    for (Object a : args) {
                                        if (a instanceof GuiGraphicsExtractor gfx) {
                                            renderHud(gfx);
                                            break;
                                        }
                                    }
                                }
                                return null;
                            }
                    );
                    try {
                        m.invoke(registry, layerId, proxy);
                        return;
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    private void registerClientTick() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            syncWorldContext(client);
            handleKeybinds(client);

            tickCounter++;
            if (tickCounter >= 20) {
                tickCounter = 0;
                refreshStatsNow(client);
            }
        });
    }

    private static Screen getCurrentScreen(Minecraft client) {
        if (client == null) return null;
        for (Method m : client.getClass().getMethods()) {
            if (m.getParameterCount() == 0 && m.getReturnType() == Screen.class) {
                try {
                    return (Screen) m.invoke(client);
                } catch (Exception ignored) {}
            }
        }
        for (Field f : client.getClass().getFields()) {
            if (f.getType() == Screen.class) {
                try {
                    return (Screen) f.get(client);
                } catch (Exception ignored) {}
            }
        }
        return null;
    }

    private static boolean isGuiHidden(Minecraft mc) {
        if (mc == null || mc.options == null) return false;
        for (Field f : mc.options.getClass().getFields()) {
            if (f.getType() == boolean.class && f.getName().toLowerCase(Locale.ROOT).contains("hidegui")) {
                try {
                    return f.getBoolean(mc.options);
                } catch (Exception ignored) {}
            }
        }
        return false;
    }

    private void syncWorldContext(Minecraft client) {
        IntegratedServer server = client.getSingleplayerServer();
        if (server == null) {
            if (currentWorldKey != null) {
                currentWorldKey = null;
                currentWorldFile = null;
                trackedStats.clear();
                cachedViews.clear();
            }
            return;
        }

        Path worldRoot = server.getWorldPath(LevelResource.ROOT).normalize();
        String worldKey = worldRoot.toString();
        if (!worldKey.equals(currentWorldKey)) {
            currentWorldKey = worldKey;
            currentWorldFile = worldRoot.resolve("statshub.txt");
            trackedStats.clear();
            cachedViews.clear();
            loadWorldStats();
            refreshStatsNow(client);
        }
    }

    private void handleKeybinds(Minecraft client) {
        if (openMenuKey != null && openMenuKey.consumeClick()) {
            Screen cur = getCurrentScreen(client);
            if (cur == null) {
                openScreen(new StatsHubScreen(null));
            } else if (cur instanceof StatsHubScreen) {
                openScreen(null);
            }
        }

        boolean changed = false;
        if (toggleBarKey != null && toggleBarKey.consumeClick()) {
            showProgressBar = !showProgressBar;
            changed = true;
        }
        if (togglePercentKey != null && togglePercentKey.consumeClick()) {
            showPercent = !showPercent;
            changed = true;
        }
        if (toggleShortKey != null && toggleShortKey.consumeClick()) {
            shortNumbers = !shortNumbers;
            changed = true;
        }
        if (toggleIconsKey != null && toggleIconsKey.consumeClick()) {
            showIcons = !showIcons;
            changed = true;
        }
        if (toggleModeLineKey != null && toggleModeLineKey.consumeClick()) {
            showModeLine = !showModeLine;
            changed = true;
        }
        if (cycleModeKey != null && cycleModeKey.consumeClick()) {
            countingMode = countingMode.next();
            changed = true;
        }
        if (toggleHudKey != null && toggleHudKey.consumeClick()) {
            hudVisible = !hudVisible;
            changed = true;
        }
        if (cycleColorKey != null && cycleColorKey.consumeClick()) {
            accentColor = accentColor.next();
            changed = true;
        }
        if (cycleBgKey != null && cycleBgKey.consumeClick()) {
            backgroundStyle = backgroundStyle.next();
            changed = true;
        }
        if (cyclePosKey != null && cyclePosKey.consumeClick()) {
            screenPosition = screenPosition.next();
            nudgeX = 0;
            nudgeY = 0;
            changed = true;
        }

        if (scaleUpKey != null && scaleUpKey.isDown()) {
            hudScale = Math.min(3.0f, hudScale + 0.03f);
            changed = true;
        }
        if (scaleDownKey != null && scaleDownKey.isDown()) {
            hudScale = Math.max(0.5f, hudScale - 0.03f);
            changed = true;
        }
        if (nudgeUpKey != null && nudgeUpKey.isDown()) {
            nudgeY -= 2;
            changed = true;
        }
        if (nudgeDownKey != null && nudgeDownKey.isDown()) {
            nudgeY += 2;
            changed = true;
        }
        if (nudgeLeftKey != null && nudgeLeftKey.isDown()) {
            nudgeX -= 2;
            changed = true;
        }
        if (nudgeRightKey != null && nudgeRightKey.isDown()) {
            nudgeX += 2;
            changed = true;
        }

        if (refreshNowKey != null && refreshNowKey.consumeClick()) {
            refreshStatsNow(client);
        }

        if (changed) {
            saveGlobalConfig();
            refreshStatsNow(client);
        }
    }

    public static void openScreen(Screen screen) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui == null) return;
        for (Method m : mc.gui.getClass().getMethods()) {
            if (m.getName().equals("setScreen") && m.getParameterCount() == 1) {
                try {
                    m.invoke(mc.gui, screen);
                    return;
                } catch (Exception ignored) {}
            }
        }
    }

    public void refreshStatsNow() {
        refreshStatsNow(Minecraft.getInstance());
    }

    public void refreshStatsNow(Minecraft client) {
        if (client == null || trackedStats.isEmpty()) {
            cachedViews.clear();
            return;
        }

        IntegratedServer server = client.getSingleplayerServer();
        LocalPlayer localPlayer = client.player;
        if (server == null || localPlayer == null) {
            return;
        }

        ServerPlayer serverPlayer = server.getPlayerList().getPlayer(localPlayer.getUUID());
        if (serverPlayer == null) {
            return;
        }

        Object statsCounter = resolvePlayerStatsCounter(serverPlayer);
        if (statsCounter == null) {
            return;
        }

        List<LiveStatView> updated = new ArrayList<>();
        for (StatEntry entry : trackedStats) {
            long val = readStatValue(statsCounter, entry.typeKey(), entry.targetKey(), countingMode);
            ItemStack icon = resolveIcon(entry.typeKey(), entry.targetKey());
            updated.add(new LiveStatView(entry, val, icon));
        }
        cachedViews.clear();
        cachedViews.addAll(updated);
    }

    private Object resolvePlayerStatsCounter(ServerPlayer player) {
        for (Method m : player.getClass().getMethods()) {
            if (m.getParameterCount() == 0 && (m.getName().equals("getStats") || m.getName().toLowerCase(Locale.ROOT).contains("stat"))) {
                try {
                    Object res = m.invoke(player);
                    if (res != null) return res;
                } catch (Exception ignored) {}
            }
        }
        return null;
    }

    private long readStatValue(Object statsCounter, String typeKey, String targetKey, CountingMode mode) {
        long base = querySingleStat(statsCounter, typeKey, targetKey);
        if (mode == CountingMode.IGNORE_DROPPED && "picked_up".equals(typeKey)) {
            long dropped = querySingleStat(statsCounter, "dropped", targetKey);
            return Math.max(0L, base - dropped);
        }
        return Math.max(0L, base);
    }

    private long querySingleStat(Object statsCounter, String typeKey, String targetKey) {
        try {
            StatType<?> statType = findStatTypeByKey(typeKey);
            if (statType == null) return 0L;

            Identifier id = Identifier.tryParse(targetKey);
            if (id == null) return 0L;

            Stat<?> stat = buildStat(statType, id);
            if (stat == null) return 0L;

            for (Method m : statsCounter.getClass().getMethods()) {
                if (m.getName().equals("getValue") && m.getParameterCount() == 1) {
                    Object out = m.invoke(statsCounter, stat);
                    if (out instanceof Number n) return n.longValue();
                }
            }
        } catch (Exception ignored) {}
        return 0L;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Stat<?> buildStat(StatType statType, Identifier id) {
        try {
            if (statType == Stats.CUSTOM) {
                return Stats.CUSTOM.get(id);
            }
            if (statType == Stats.BLOCK_MINED) {
                Block block = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
                if (block != null) return statType.get(block);
            }
            if (statType == Stats.ITEM_CRAFTED || statType == Stats.ITEM_USED || statType == Stats.ITEM_PICKED_UP || statType == Stats.ITEM_DROPPED || statType == Stats.ITEM_BROKEN) {
                Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
                if (item != null) return statType.get(item);
            }
            if (statType == Stats.ENTITY_KILLED || statType == Stats.ENTITY_KILLED_BY) {
                EntityType<?> entityType = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
                if (entityType != null) return statType.get(entityType);
            }
            for (Method m : statType.getClass().getMethods()) {
                if (m.getName().equals("get") && m.getParameterCount() == 1) {
                    Class<?> p = m.getParameterTypes()[0];
                    if (p == Identifier.class) return (Stat<?>) m.invoke(statType, id);
                    if (p == Block.class) {
                        Block b = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
                        if (b != null) return (Stat<?>) m.invoke(statType, b);
                    }
                    if (p == Item.class) {
                        Item it = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
                        if (it != null) return (Stat<?>) m.invoke(statType, it);
                    }
                    if (p == EntityType.class) {
                        EntityType<?> et = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
                        if (et != null) return (Stat<?>) m.invoke(statType, et);
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static StatType<?> findStatTypeByKey(String typeKey) {
        return switch (typeKey) {
            case "mined" -> Stats.BLOCK_MINED;
            case "broken" -> Stats.ITEM_BROKEN;
            case "crafted" -> Stats.ITEM_CRAFTED;
            case "used" -> Stats.ITEM_USED;
            case "picked_up" -> Stats.ITEM_PICKED_UP;
            case "dropped" -> Stats.ITEM_DROPPED;
            case "killed" -> Stats.ENTITY_KILLED;
            case "killed_by" -> Stats.ENTITY_KILLED_BY;
            case "custom" -> Stats.CUSTOM;
            default -> null;
        };
    }

    private static Item resolveSpawnEggItem(EntityType<?> entityType) {
        try {
            Object raw = SpawnEggItem.byId(entityType);
            if (raw instanceof Item item) return item;
            if (raw instanceof Optional<?> opt && opt.isPresent()) {
                Object inner = opt.get();
                if (inner instanceof Item item) return item;
                Method valMethod = inner.getClass().getMethod("value");
                Object v = valMethod.invoke(inner);
                if (v instanceof Item item) return item;
            }
        } catch (Exception ignored) {}
        return Items.BONE;
    }

    public static ItemStack resolveIcon(String typeKey, String targetKey) {
        Identifier id = Identifier.tryParse(targetKey);
        if (id == null) return new ItemStack(Items.CLOCK);

        if ("mined".equals(typeKey)) {
            Block block = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
            if (block != null) {
                Item blockItem = block.asItem();
                if (blockItem != null && blockItem != Items.AIR) {
                    return new ItemStack(blockItem);
                }
            }
        }
        if ("broken".equals(typeKey) || "crafted".equals(typeKey) || "used".equals(typeKey)
                || "picked_up".equals(typeKey) || "dropped".equals(typeKey)) {
            Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
            if (item != null && item != Items.AIR) {
                return new ItemStack(item);
            }
        }
        if ("killed".equals(typeKey) || "killed_by".equals(typeKey)) {
            EntityType<?> entityType = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
            if (entityType != null) {
                return new ItemStack(resolveSpawnEggItem(entityType));
            }
            return new ItemStack(Items.BONE);
        }
        if ("custom".equals(typeKey)) {
            String path = id.getPath();
            if (path.contains("time") || path.contains("play") || path.contains("minute") || path.contains("tick") || path.contains("sleep") || path.contains("rest")) {
                return new ItemStack(Items.CLOCK);
            }
            if (path.contains("walk") || path.contains("sprint") || path.contains("swim") || path.contains("fly") || path.contains("climb") || path.contains("boat") || path.contains("horse") || path.contains("minecart")) {
                return new ItemStack(Items.LEATHER_BOOTS);
            }
            if (path.contains("jump")) return new ItemStack(Items.RABBIT_FOOT);
            if (path.contains("damage")) return new ItemStack(Items.IRON_SWORD);
            if (path.contains("fish")) return new ItemStack(Items.FISHING_ROD);
            if (path.contains("enchant")) return new ItemStack(Items.ENCHANTING_TABLE);
            if (path.contains("chest") || path.contains("barrel") || path.contains("shulker")) return new ItemStack(Items.CHEST);
            if (path.contains("death")) return new ItemStack(Items.SKELETON_SKULL);
            return new ItemStack(Items.CLOCK);
        }
        return new ItemStack(Items.CLOCK);
    }

    public List<StatEntry> getTrackedStats() {
        return List.copyOf(trackedStats);
    }

    public void addOrUpdateStat(String typeKey, String targetKey, String displayName, long goal) {
        long safeGoal = Math.max(1L, goal);
        StatEntry updated = new StatEntry(typeKey, targetKey, displayName, safeGoal);

        for (int i = 0; i < trackedStats.size(); i++) {
            StatEntry existing = trackedStats.get(i);
            if (existing.typeKey().equals(typeKey) && existing.targetKey().equals(targetKey)) {
                trackedStats.set(i, updated);
                saveWorldStats();
                refreshStatsNow();
                return;
            }
        }

        if (trackedStats.size() >= MAX_TRACKED_STATS) {
            trackedStats.remove(trackedStats.size() - 1);
        }
        trackedStats.add(updated);
        saveWorldStats();
        refreshStatsNow();
    }

    public void removeStatAt(int index) {
        if (index >= 0 && index < trackedStats.size()) {
            trackedStats.remove(index);
            saveWorldStats();
            refreshStatsNow();
        }
    }

    private Path globalConfigPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("diamondcounter.txt");
    }

    public void saveGlobalConfig() {
        Path path = globalConfigPath();
        Map<String, String> kv = new LinkedHashMap<>();
        kv.put("scale", String.format(Locale.ROOT, "%.2f", hudScale));
        kv.put("color", accentColor.name());
        kv.put("background", backgroundStyle.name());
        kv.put("position", screenPosition.name());
        kv.put("nudgeX", Integer.toString(nudgeX));
        kv.put("nudgeY", Integer.toString(nudgeY));
        kv.put("progressBar", Boolean.toString(showProgressBar));
        kv.put("percent", Boolean.toString(showPercent));
        kv.put("shortNumbers", Boolean.toString(shortNumbers));
        kv.put("icons", Boolean.toString(showIcons));
        kv.put("modeLine", Boolean.toString(showModeLine));
        kv.put("mode", countingMode.name());
        kv.put("visible", Boolean.toString(hudVisible));

        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, String> e : kv.entrySet()) {
            lines.add(e.getKey() + "=" + e.getValue());
        }
        try {
            Files.createDirectories(path.getParent());
            Files.write(path, lines, StandardCharsets.UTF_8);
        } catch (IOException ignored) {}
    }

    private void loadGlobalConfig() {
        Path path = globalConfigPath();
        if (!Files.exists(path)) {
            saveGlobalConfig();
            return;
        }
        try {
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                int idx = line.indexOf('=');
                if (idx <= 0) continue;
                String k = line.substring(0, idx).trim();
                String v = line.substring(idx + 1).trim();
                switch (k) {
                    case "scale" -> hudScale = clamp(parseFloatSafe(v, 1.0f), 0.5f, 3.0f);
                    case "color" -> accentColor = parseEnumSafe(AccentColor.class, v, AccentColor.CYAN);
                    case "background" -> backgroundStyle = parseEnumSafe(BackgroundStyle.class, v, BackgroundStyle.BLACK);
                    case "position" -> screenPosition = parseEnumSafe(ScreenPosition.class, v, ScreenPosition.TOP_LEFT);
                    case "nudgeX" -> nudgeX = parseIntSafe(v, 0);
                    case "nudgeY" -> nudgeY = parseIntSafe(v, 0);
                    case "progressBar" -> showProgressBar = Boolean.parseBoolean(v);
                    case "percent" -> showPercent = Boolean.parseBoolean(v);
                    case "shortNumbers" -> shortNumbers = Boolean.parseBoolean(v);
                    case "icons" -> showIcons = Boolean.parseBoolean(v);
                    case "modeLine" -> showModeLine = Boolean.parseBoolean(v);
                    case "mode" -> countingMode = parseEnumSafe(CountingMode.class, v, CountingMode.MATCH_MINECRAFT);
                    case "visible" -> hudVisible = Boolean.parseBoolean(v);
                    default -> {}
                }
            }
        } catch (IOException ignored) {}
    }

    private void saveWorldStats() {
        if (currentWorldFile == null) return;
        List<String> lines = new ArrayList<>();
        for (StatEntry e : trackedStats) {
            String safeName = e.displayName().replace("|", "/");
            lines.add(e.typeKey() + "|" + e.targetKey() + "|" + e.goal() + "|" + safeName);
        }
        try {
            Files.createDirectories(currentWorldFile.getParent());
            Files.write(currentWorldFile, lines, StandardCharsets.UTF_8);
        } catch (IOException ignored) {}
    }

    private void loadWorldStats() {
        trackedStats.clear();
        if (currentWorldFile == null || !Files.exists(currentWorldFile)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(currentWorldFile, StandardCharsets.UTF_8)) {
                if (trackedStats.size() >= MAX_TRACKED_STATS) break;
                String[] parts = line.split("\\|", 4);
                if (parts.length < 3) continue;
                String typeKey = parts[0].trim();
                String targetKey = parts[1].trim();
                long goal = Math.max(1L, parseLongSafe(parts[2].trim(), 1L));
                String name = parts.length >= 4 && !parts[3].isBlank() ? parts[3].trim() : formatFallbackName(targetKey);
                trackedStats.add(new StatEntry(typeKey, targetKey, name, goal));
            }
        } catch (IOException ignored) {}
    }

    public static String formatFallbackName(String targetKey) {
        int colon = targetKey.indexOf(':');
        String raw = colon >= 0 ? targetKey.substring(colon + 1) : targetKey;
        return raw.replace('_', ' ');
    }

    public static String formatCount(long value, boolean shortFormat) {
        if (!shortFormat) {
            return String.format(Locale.US, "%,d", value);
        }
        if (value >= 1_000_000_000L) {
            return trimTrailingZeros(String.format(Locale.US, "%.2f", value / 1_000_000_000.0)) + "B";
        }
        if (value >= 1_000_000L) {
            return trimTrailingZeros(String.format(Locale.US, "%.2f", value / 1_000_000.0)) + "M";
        }
        if (value >= 1_000L) {
            return trimTrailingZeros(String.format(Locale.US, "%.2f", value / 1_000.0)) + "K";
        }
        return Long.toString(value);
    }

    private static String trimTrailingZeros(String s) {
        if (!s.contains(".")) return s;
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    public void renderHud(GuiGraphicsExtractor graphics) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || isGuiHidden(mc)) return;
        if (!hudVisible || trackedStats.isEmpty()) return;

        if (cachedViews.size() != trackedStats.size()) {
            refreshStatsNow(mc);
        }
        if (cachedViews.isEmpty()) return;

        Font font = mc.font;
        int rowHeight = showProgressBar ? 24 : 14;
        int padding = 6;
        int boxWidth = 178;
        int contentHeight = cachedViews.size() * rowHeight + (showModeLine ? 12 : 0);
        int boxHeight = padding * 2 + contentHeight;

        int screenW = mc.getWindow().getGuiScaledWidth();
        int screenH = mc.getWindow().getGuiScaledHeight();

        int scaledW = Math.round(boxWidth * hudScale);
        int scaledH = Math.round(boxHeight * hudScale);

        int baseX = switch (screenPosition) {
            case TOP_LEFT, BOTTOM_LEFT -> 6;
            case TOP_RIGHT, BOTTOM_RIGHT -> screenW - scaledW - 6;
            case TOP_CENTER, BOTTOM_CENTER -> (screenW - scaledW) / 2;
        };

        int hotbarClearance = 26;
        int baseY = switch (screenPosition) {
            case TOP_LEFT, TOP_RIGHT, TOP_CENTER -> 6;
            case BOTTOM_LEFT, BOTTOM_RIGHT, BOTTOM_CENTER -> screenH - scaledH - hotbarClearance;
        };

        int maxX = Math.max(0, screenW - scaledW);
        int maxY = Math.max(0, screenH - scaledH - (isBottomPosition(screenPosition) ? hotbarClearance : 0));

        int finalX = clamp(baseX + nudgeX, 0, maxX);
        int finalY = clamp(baseY + nudgeY, 0, maxY);

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) finalX, (float) finalY);
        pose.scale(hudScale, hudScale);

        if (backgroundStyle.argb != 0) {
            graphics.fill(0, 0, boxWidth, boxHeight, backgroundStyle.argb);
        }

        int yCursor = padding;
        for (LiveStatView view : cachedViews) {
            int textX = padding;
            if (showIcons) {
                drawItemIcon(graphics, view.icon, padding, yCursor + (showProgressBar ? 1 : -2));
                textX += 20;
            }

            String pctText = showPercent
                    ? String.format(Locale.US, " (%.1f%%)", Math.min(999.9, (view.current * 100.0) / Math.max(1L, view.entry.goal())))
                    : "";
            String line = view.entry.displayName() + ": "
                    + formatCount(view.current, shortNumbers) + " / "
                    + formatCount(view.entry.goal(), shortNumbers) + pctText;

            String clipped = font.plainSubstrByWidth(line, boxWidth - textX - padding);
            graphics.text(font, clipped, textX, yCursor + 1, 0xFFFFFFFF, true);

            if (showProgressBar) {
                int barX = textX;
                int barY = yCursor + 12;
                int barW = boxWidth - barX - padding;
                int barH = 5;
                graphics.fill(barX, barY, barX + barW, barY + barH, 0x88111827);
                double ratio = Math.min(1.0, Math.max(0.0, (double) view.current / (double) Math.max(1L, view.entry.goal())));
                int fillW = (int) Math.round(barW * ratio);
                if (fillW > 0) {
                    graphics.fill(barX, barY, barX + fillW, barY + barH, accentColor.argb);
                }
            }

            yCursor += rowHeight;
        }

        if (showModeLine) {
            String modeText = "Mode: " + countingMode.label;
            graphics.text(font, modeText, padding, boxHeight - padding - 8, 0xFF9CA3AF, false);
        }

        pose.popMatrix();
    }

    private static boolean isBottomPosition(ScreenPosition pos) {
        return pos == ScreenPosition.BOTTOM_LEFT || pos == ScreenPosition.BOTTOM_RIGHT || pos == ScreenPosition.BOTTOM_CENTER;
    }

    private static void drawItemIcon(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y) {
        if (stack == null || stack.isEmpty()) return;
        for (Method m : graphics.getClass().getMethods()) {
            if (m.getName().equals("item") && m.getParameterCount() == 3) {
                try {
                    m.invoke(graphics, stack, x, y);
                    return;
                } catch (Exception ignored) {}
            }
        }
    }

    public float getHudScale() { return hudScale; }
    public AccentColor getAccentColor() { return accentColor; }
    public BackgroundStyle getBackgroundStyle() { return backgroundStyle; }
    public ScreenPosition getScreenPosition() { return screenPosition; }
    public boolean isShowProgressBar() { return showProgressBar; }
    public boolean isShowPercent() { return showPercent; }
    public boolean isShortNumbers() { return shortNumbers; }
    public boolean isShowIcons() { return showIcons; }
    public boolean isShowModeLine() { return showModeLine; }
    public CountingMode getCountingMode() { return countingMode; }
    public boolean isHudVisible() { return hudVisible; }

    public void setHudScale(float s) { hudScale = clamp(s, 0.5f, 3.0f); saveGlobalConfig(); }
    public void cycleColor() { accentColor = accentColor.next(); saveGlobalConfig(); }
    public void cycleBackground() { backgroundStyle = backgroundStyle.next(); saveGlobalConfig(); }
    public void cyclePosition() { screenPosition = screenPosition.next(); nudgeX = 0; nudgeY = 0; saveGlobalConfig(); }
    public void toggleProgressBar() { showProgressBar = !showProgressBar; saveGlobalConfig(); }
    public void togglePercent() { showPercent = !showPercent; saveGlobalConfig(); }
    public void toggleShortNumbers() { shortNumbers = !shortNumbers; saveGlobalConfig(); }
    public void toggleIcons() { showIcons = !showIcons; saveGlobalConfig(); }
    public void toggleModeLine() { showModeLine = !showModeLine; saveGlobalConfig(); }
    public void cycleCountingMode() { countingMode = countingMode.next(); saveGlobalConfig(); refreshStatsNow(); }
    public void toggleHudVisible() { hudVisible = !hudVisible; saveGlobalConfig(); }

    private static float clamp(float v, float min, float max) { return Math.max(min, Math.min(max, v)); }
    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
    private static float parseFloatSafe(String s, float def) { try { return Float.parseFloat(s); } catch (Exception e) { return def; } }
    private static int parseIntSafe(String s, int def) { try { return Integer.parseInt(s); } catch (Exception e) { return def; } }
    private static long parseLongSafe(String s, long def) { try { return Long.parseLong(s); } catch (Exception e) { return def; } }

    private static <E extends Enum<E>> E parseEnumSafe(Class<E> cls, String v, E def) {
        try { return Enum.valueOf(cls, v); } catch (Exception e) { return def; }
    }
}
