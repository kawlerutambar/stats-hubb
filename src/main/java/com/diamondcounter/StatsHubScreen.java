package com.diamondcounter;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class StatsHubScreen extends Screen {
    private static final String[] TYPE_FILTERS = {
            "all", "mined", "broken", "crafted", "used", "picked_up", "dropped", "killed", "killed_by", "custom"
    };

    public record StatCatalogItem(String typeKey, String targetKey, String label) {
        public String searchableText() {
            return (typeKey + " " + targetKey + " " + label).toLowerCase(Locale.ROOT);
        }
    }

    private final Screen parent;
    private final List<StatCatalogItem> allStats = new ArrayList<>();
    private final List<StatCatalogItem> filteredStats = new ArrayList<>();

    private EditBox searchBox;
    private EditBox goalBox;
    private StatCatalogItem selectedStat;
    private int filterIndex = 0;
    private int catalogPage = 0;
    private int catalogPerPage = 7;

    private Button filterButton;
    private Button prevPageButton;
    private Button nextPageButton;
    private Button addUpdateButton;
    private final List<Button> catalogRowButtons = new ArrayList<>();
    private final List<Button> activeRowButtons = new ArrayList<>();

    public StatsHubScreen(Screen parent) {
        super(Component.literal("Stats Hub"));
        this.parent = parent;
        buildCatalog();
        applyFilter();
    }

    private void buildCatalog() {
        allStats.clear();

        for (Block block : BuiltInRegistries.BLOCK) {
            Identifier id = BuiltInRegistries.BLOCK.getKey(block);
            if (id != null && !id.getPath().equals("air")) {
                String label = humanize(id.getPath()) + " (mined)";
                allStats.add(new StatCatalogItem("mined", id.toString(), label));
            }
        }

        for (Item item : BuiltInRegistries.ITEM) {
            Identifier id = BuiltInRegistries.ITEM.getKey(item);
            if (id == null || id.getPath().equals("air")) continue;
            String base = humanize(id.getPath());
            if (item.getMaxDamage() > 0) {
                allStats.add(new StatCatalogItem("broken", id.toString(), base + " (broken)"));
            }
            allStats.add(new StatCatalogItem("crafted", id.toString(), base + " (crafted)"));
            allStats.add(new StatCatalogItem("used", id.toString(), base + " (used)"));
            allStats.add(new StatCatalogItem("picked_up", id.toString(), base + " (picked up)"));
            allStats.add(new StatCatalogItem("dropped", id.toString(), base + " (dropped)"));
        }

        for (EntityType<?> entityType : BuiltInRegistries.ENTITY_TYPE) {
            Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entityType);
            if (id == null) continue;
            String base = humanize(id.getPath());
            allStats.add(new StatCatalogItem("killed", id.toString(), base + " (killed)"));
            allStats.add(new StatCatalogItem("killed_by", id.toString(), base + " (killed by)"));
        }

        for (Identifier customId : BuiltInRegistries.CUSTOM_STAT) {
            String base = humanize(customId.getPath());
            allStats.add(new StatCatalogItem("custom", customId.toString(), base + " (custom)"));
        }

        allStats.sort(Comparator.comparing(StatCatalogItem::label, String.CASE_INSENSITIVE_ORDER));
        if (!allStats.isEmpty()) {
            selectedStat = allStats.get(0);
        }
    }

    @Override
    protected void init() {
        catalogRowButtons.clear();
        activeRowButtons.clear();

        int leftX = 14;
        int topY = 24;
        int colW = Math.min(260, Math.max(170, (this.width / 2) - 24));

        searchBox = new EditBox(this.font, leftX, topY, colW - 86, 18, Component.literal("Search stats"));
        searchBox.setHint(Component.literal("Search words..."));
        searchBox.setResponder(text -> {
            catalogPage = 0;
            applyFilter();
            refreshCatalogButtons();
        });
        this.addRenderableWidget(searchBox);

        filterButton = Button.builder(Component.literal("Type: " + TYPE_FILTERS[filterIndex]), btn -> {
            filterIndex = (filterIndex + 1) % TYPE_FILTERS.length;
            filterButton.setMessage(Component.literal("Type: " + TYPE_FILTERS[filterIndex]));
            catalogPage = 0;
            applyFilter();
            refreshCatalogButtons();
        }).bounds(leftX + colW - 82, topY, 82, 18).build();
        this.addRenderableWidget(filterButton);

        int listStartY = topY + 22;
        for (int i = 0; i < catalogPerPage; i++) {
            final int rowIdx = i;
            Button rowBtn = Button.builder(Component.literal(""), btn -> {
                int actualIndex = catalogPage * catalogPerPage + rowIdx;
                if (actualIndex >= 0 && actualIndex < filteredStats.size()) {
                    selectedStat = filteredStats.get(actualIndex);
                    updateAddButtonLabel();
                }
            }).bounds(leftX, listStartY + i * 21, colW, 19).build();
            catalogRowButtons.add(rowBtn);
            this.addRenderableWidget(rowBtn);
        }

        int navY = listStartY + catalogPerPage * 21 + 2;
        prevPageButton = Button.builder(Component.literal("< Prev"), btn -> {
            if (catalogPage > 0) {
                catalogPage--;
                refreshCatalogButtons();
            }
        }).bounds(leftX, navY, 56, 18).build();
        this.addRenderableWidget(prevPageButton);

        nextPageButton = Button.builder(Component.literal("Next >"), btn -> {
            int maxPage = Math.max(0, (filteredStats.size() - 1) / catalogPerPage);
            if (catalogPage < maxPage) {
                catalogPage++;
                refreshCatalogButtons();
            }
        }).bounds(leftX + colW - 56, navY, 56, 18).build();
        this.addRenderableWidget(nextPageButton);

        int rightX = leftX + colW + 16;
        int rightW = Math.max(160, this.width - rightX - 14);

        goalBox = new EditBox(this.font, rightX, topY, 84, 18, Component.literal("Goal"));
        goalBox.setValue("1000");
        this.addRenderableWidget(goalBox);

        addUpdateButton = Button.builder(Component.literal("Add / Update on screen"), btn -> {
            if (selectedStat != null) {
                long goal = parseGoal(goalBox.getValue());
                String cleanName = cleanDisplayName(selectedStat.label());
                DiamondCounterClient.get().addOrUpdateStat(selectedStat.typeKey(), selectedStat.targetKey(), cleanName, goal);
                refreshActiveButtons();
            }
        }).bounds(rightX + 88, topY, Math.max(90, rightW - 88), 18).build();
        this.addRenderableWidget(addUpdateButton);

        int activeTopY = topY + 34;
        for (int i = 0; i < DiamondCounterClient.MAX_TRACKED_STATS; i++) {
            final int idx = i;
            Button activeBtn = Button.builder(Component.literal(""), btn -> {
                DiamondCounterClient.get().removeStatAt(idx);
                refreshActiveButtons();
            }).bounds(rightX, activeTopY + i * 19, rightW, 17).build();
            activeRowButtons.add(activeBtn);
            this.addRenderableWidget(activeBtn);
        }

        int togglesY = activeTopY + DiamondCounterClient.MAX_TRACKED_STATS * 19 + 14;
        int halfW = (rightW - 4) / 2;
        DiamondCounterClient mod = DiamondCounterClient.get();

        addToggle(rightX, togglesY, halfW, () -> "Bar: " + onOff(mod.isShowProgressBar()), mod::toggleProgressBar);
        addToggle(rightX + halfW + 4, togglesY, halfW, () -> "Percent: " + onOff(mod.isShowPercent()), mod::togglePercent);

        addToggle(rightX, togglesY + 21, halfW, () -> "Short #: " + onOff(mod.isShortNumbers()), mod::toggleShortNumbers);
        addToggle(rightX + halfW + 4, togglesY + 21, halfW, () -> "Icons: " + onOff(mod.isShowIcons()), mod::toggleIcons);

        addToggle(rightX, togglesY + 42, halfW, () -> "Mode Line: " + onOff(mod.isShowModeLine()), mod::toggleModeLine);
        addToggle(rightX + halfW + 4, togglesY + 42, halfW, () -> "HUD: " + onOff(mod.isHudVisible()), mod::toggleHudVisible);

        addToggle(rightX, togglesY + 63, rightW, () -> "Counting: " + mod.getCountingMode().label, mod::cycleCountingMode);

        addToggle(rightX, togglesY + 84, halfW, () -> "Color: " + mod.getAccentColor().label, mod::cycleColor);
        addToggle(rightX + halfW + 4, togglesY + 84, halfW, () -> "BG: " + mod.getBackgroundStyle().label, mod::cycleBackground);

        addToggle(rightX, togglesY + 105, rightW, () -> "Pos: " + mod.getScreenPosition().label, mod::cyclePosition);

        int sizeW = (rightW - 12) / 3;
        addToggle(rightX, togglesY + 126, sizeW, () -> "Size -", () -> mod.setHudScale(mod.getHudScale() - 0.1f));
        addToggle(rightX + sizeW + 6, togglesY + 126, sizeW, () -> "Size +", () -> mod.setHudScale(mod.getHudScale() + 0.1f));
        addToggle(rightX + (sizeW + 6) * 2, togglesY + 126, sizeW, () -> "Refresh", mod::refreshStatsNow);

        refreshCatalogButtons();
        refreshActiveButtons();
        updateAddButtonLabel();
    }

    private void addToggle(int x, int y, int w, java.util.function.Supplier<String> labelFn, Runnable action) {
        Button b = Button.builder(Component.literal(labelFn.get()), btn -> {
            action.run();
            btn.setMessage(Component.literal(labelFn.get()));
        }).bounds(x, y, w, 18).build();
        this.addRenderableWidget(b);
    }

    private void applyFilter() {
        filteredStats.clear();
        String query = searchBox != null ? searchBox.getValue().trim().toLowerCase(Locale.ROOT) : "";
        String[] words = query.isEmpty() ? new String[0] : query.split("\\s+");
        String typeFilter = TYPE_FILTERS[filterIndex];

        for (StatCatalogItem item : allStats) {
            if (!"all".equals(typeFilter) && !item.typeKey().equals(typeFilter)) {
                continue;
            }
            String hay = item.searchableText();
            boolean matchAll = true;
            for (String w : words) {
                if (!hay.contains(w)) {
                    matchAll = false;
                    break;
                }
            }
            if (matchAll) {
                filteredStats.add(item);
            }
        }
    }

    private void refreshCatalogButtons() {
        int maxPage = Math.max(0, (filteredStats.size() - 1) / catalogPerPage);
        if (catalogPage > maxPage) catalogPage = maxPage;

        for (int i = 0; i < catalogRowButtons.size(); i++) {
            Button btn = catalogRowButtons.get(i);
            int idx = catalogPage * catalogPerPage + i;
            if (idx < filteredStats.size()) {
                StatCatalogItem item = filteredStats.get(idx);
                boolean isSel = selectedStat != null && selectedStat.typeKey().equals(item.typeKey()) && selectedStat.targetKey().equals(item.targetKey());
                String prefix = isSel ? "> " : "";
                btn.setMessage(Component.literal(prefix + item.label()));
                setWidgetVisible(btn, true);
            } else {
                btn.setMessage(Component.literal(""));
                setWidgetVisible(btn, false);
            }
        }

        if (prevPageButton != null) prevPageButton.active = catalogPage > 0;
        if (nextPageButton != null) nextPageButton.active = catalogPage < maxPage;
    }

    private void refreshActiveButtons() {
        List<DiamondCounterClient.StatEntry> active = DiamondCounterClient.get().getTrackedStats();
        for (int i = 0; i < activeRowButtons.size(); i++) {
            Button btn = activeRowButtons.get(i);
            if (i < active.size()) {
                DiamondCounterClient.StatEntry e = active.get(i);
                btn.setMessage(Component.literal("x " + e.displayName() + " (" + e.goal() + ")"));
                setWidgetVisible(btn, true);
            } else {
                btn.setMessage(Component.literal(""));
                setWidgetVisible(btn, false);
            }
        }
    }

    private void updateAddButtonLabel() {
        if (addUpdateButton != null && selectedStat != null) {
            addUpdateButton.setMessage(Component.literal("Add / Update on screen"));
        }
    }

    private static void setWidgetVisible(Object widget, boolean visible) {
        try {
            Field f = net.minecraft.client.gui.components.AbstractWidget.class.getDeclaredField("visible");
            f.setAccessible(true);
            f.setBoolean(widget, visible);
        } catch (Exception ignored) {}
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, this.width, this.height, 0xA0000000);
        graphics.text(this.font, "Stats Hub", 14, 10, 0xFFFFFFFF, true);

        int leftX = 14;
        int colW = Math.min(260, Math.max(170, (this.width / 2) - 24));
        int rightX = leftX + colW + 16;

        int maxPage = Math.max(1, (int) Math.ceil(filteredStats.size() / (double) catalogPerPage));
        int navY = 24 + 22 + catalogPerPage * 21 + 6;
        String pageLabel = "Page " + (catalogPage + 1) + "/" + maxPage + " (" + filteredStats.size() + ")";
        graphics.text(this.font, pageLabel, leftX + 62, navY, 0xFFD1D5DB, false);

        if (selectedStat != null) {
            graphics.text(this.font, "Selected: " + selectedStat.label(), rightX, 10, 0xFF93C5FD, false);
        }
        graphics.text(this.font, "On screen now (click to remove):", rightX, 46, 0xFFE5E7EB, false);

        super.extractRenderState(graphics);
    }

    @Override
    public void onClose() {
        DiamondCounterClient.openScreen(parent);
    }

    private static long parseGoal(String raw) {
        try {
            String cleaned = raw.replace(",", "").trim();
            return Math.max(1L, Long.parseLong(cleaned));
        } catch (Exception e) {
            return 1000L;
        }
    }

    private static String cleanDisplayName(String labelWithType) {
        int paren = labelWithType.lastIndexOf(" (");
        return paren > 0 ? labelWithType.substring(0, paren) : labelWithType;
    }

    private static String humanize(String idPath) {
        String[] parts = idPath.split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    private static String onOff(boolean b) {
        return b ? "ON" : "OFF";
    }
}
