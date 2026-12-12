package com.arrowdodge.config;

import com.google.common.collect.ImmutableList;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.gui.button.IButtonActionListener;
import fi.dy.masa.malilib.util.StringUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 本模组专属配置界面，基于 MaLiLib 的 {@link GuiConfigsBase}。
 * 按「箭矢躲避菜单.xlsx」重组为 显示 / 检测 / 辅助 / 日志 / 热键 五个标签页，
 * 每个标签页内用分组标题呈现 Excel 的子菜单结构；进入界面时按当前语言刷新中英文。
 */
public class ConfigUi extends GuiConfigsBase {
    private static Tab tab = Tab.DISPLAY;

    public ConfigUi(@Nullable Screen parent) {
        super(10, 50, "arrow-dodge", parent,
                StringUtils.translate("arrow-dodge.gui.title"));
        ConfigI18n.apply();
    }

    public ConfigUi() {
        this(Minecraft.getInstance().screen);
    }

    public static void refresh() {
        if (Minecraft.getInstance().screen instanceof ConfigUi gui) {
            gui.initGui();
        }
    }

    @Override
    public void initGui() {
        ConfigI18n.apply();
        super.initGui();
        this.clearOptions();

        int x = 10;
        int y = 26;
        for (Tab t : Tab.values()) {
            ButtonGeneric button = new ButtonGeneric(x, y, -1, 20, t.getDisplayName(), t.getComment());
            button.setEnabled(ConfigUi.tab != t);
            this.addButton(button, new ButtonListener(t, this));
            x += button.getWidth() + 2;
        }
    }

    public void reset() {
        reCreateListWidget();
        Objects.requireNonNull(getListWidget()).resetScrollbarPosition();
        initGui();
    }

    @Override
    public List<ConfigOptionWrapper> getConfigs() {
        ImmutableList.Builder<ConfigOptionWrapper> builder = ImmutableList.builder();
        for (ConfigOptionWrapper w : tab.getConfigs()) {
            builder.add(w);
        }
        return builder.build();
    }

    /** 每项为分组标题（LABEL）或其下的配置项（CONFIG） */
    private static ConfigOptionWrapper label(String key) {
        return new ConfigOptionWrapper(StringUtils.translate(key));
    }

    private static void addAll(List<ConfigOptionWrapper> out, List<IConfigBase> configs) {
        for (IConfigBase c : configs) out.add(new ConfigOptionWrapper(c));
    }

    /** 按 Excel 的四大类 + 日志，分组呈现 */
    public enum Tab {
        DISPLAY("arrow-dodge.gui.tab.display", "arrow-dodge.gui.tab.display.desc"),
        DETECTION("arrow-dodge.gui.tab.detection", "arrow-dodge.gui.tab.detection.desc"),
        ASSIST("arrow-dodge.gui.tab.assist", "arrow-dodge.gui.tab.assist.desc"),
        LOGGING("arrow-dodge.gui.tab.logging", "arrow-dodge.gui.tab.logging.desc"),
        HOTKEYS("arrow-dodge.gui.tab.hotkeys", "arrow-dodge.gui.tab.hotkeys.desc");

        private final String nameKey;
        private final String commentKey;

        Tab(String nameKey, String commentKey) {
            this.nameKey = nameKey;
            this.commentKey = commentKey;
        }

        public String getDisplayName() { return StringUtils.translate(nameKey); }
        public String getComment() { return StringUtils.translate(commentKey); }

        public List<ConfigOptionWrapper> getConfigs() {
            List<ConfigOptionWrapper> out = new ArrayList<>();
            switch (this) {
                case DISPLAY -> {
                    out.add(label("arrow-dodge.grp.display.main"));
                    addOne(out, ModConfig.Hud.HUD_ENABLED);
                    addOne(out, ModConfig.Hud.HUD_MODE);
                    addOne(out, ModConfig.Hud.SHOW_SELF);
                    addOne(out, ModConfig.Hud.ACTIONBAR_LINGER);

                    out.add(label("arrow-dodge.grp.display.info"));
                    addAll(out, List.of(
                            ModConfig.Hud.HUD_SHOW_TITLE, ModConfig.Hud.HUD_SHOW_ENEMY,
                            ModConfig.Hud.HUD_SHOW_KIND, ModConfig.Hud.HUD_SHOW_DAMAGE,
                            ModConfig.Hud.HUD_SHOW_TIME, ModConfig.Hud.HUD_SHOW_DISTANCE,
                            ModConfig.Hud.HUD_SHOW_DIRECTION, ModConfig.Hud.HUD_SHOW_COUNT,
                            ModConfig.Hud.HUD_SHOW_EVENTS));

                    out.add(label("arrow-dodge.grp.display.layout"));
                    addAll(out, List.of(
                            ModConfig.Hud.HUD_X, ModConfig.Hud.HUD_Y, ModConfig.Hud.HUD_SCALE,
                            ModConfig.Hud.HUD_ALIGN, ModConfig.Hud.HUD_LINE_GAP));

                    out.add(label("arrow-dodge.grp.display.color"));
                    addAll(out, List.of(
                            ModConfig.Hud.HUD_BACKGROUND, ModConfig.Hud.HUD_BG_COLOR,
                            ModConfig.Hud.HUD_TEXT_COLOR, ModConfig.Hud.HUD_ACCENT_COLOR));

                    out.add(label("arrow-dodge.grp.display.alert"));
                    addAll(out, ModConfig.Alert.OPTIONS);

                    out.add(label("arrow-dodge.grp.display.suggestion"));
                    addOne(out, ModConfig.Hud.SUGGESTION_ENABLED);

                    out.add(label("arrow-dodge.grp.display.dot"));
                    addAll(out, List.of(
                            ModConfig.Hud.SHOW_DOT, ModConfig.Hud.DOT_SHAPE, ModConfig.Hud.DOT_SIZE,
                            ModConfig.Hud.DOT_BORDER_WIDTH, ModConfig.Hud.DOT_FILL_ENABLED,
                            ModConfig.Hud.DOT_FILL_COLOR, ModConfig.Hud.DOT_BORDER_COLOR,
                            ModConfig.Hud.MAX_INDICATORS));

                    out.add(label("arrow-dodge.grp.display.arrow"));
                    addAll(out, List.of(
                            ModConfig.Hud.SHOW_EDGE_ARROW, ModConfig.Hud.ARROW_SIZE,
                            ModConfig.Hud.ARROW_DISTANCE, ModConfig.Hud.ARROW_COLOR));

                    out.add(label("arrow-dodge.grp.display.crosshair"));
                    addAll(out, List.of(
                            ModConfig.Hud.CROSSHAIR_COLOR, ModConfig.Hud.CROSSHAIR_THREAT_COLOR,
                            ModConfig.Hud.CROSSHAIR_SIZE));
                }
                case DETECTION -> {
                    out.add(label("arrow-dodge.grp.detection.main"));
                    addAll(out, List.of(
                            ModConfig.Detection.ENABLED, ModConfig.Detection.SIMULATION_STEPS,
                            ModConfig.Detection.DISTANCE_CHECK, ModConfig.Detection.ALL_PROJECTILES,
                            ModConfig.Detection.IGNORE_OWN, ModConfig.Detection.SCAN_RADIUS,
                            ModConfig.Detection.MAX_PROJECTILES));

                    out.add(label("arrow-dodge.grp.detection.infer"));
                    addOne(out, ModConfig.Detection.INFER_ENCHANTMENTS);

                    out.add(label("arrow-dodge.grp.detection.highspeed"));
                    addAll(out, List.of(
                            ModConfig.Detection.HIGH_SPEED_THREAT, ModConfig.Detection.HIGH_SPEED_SAFE_RANGE,
                            ModConfig.Detection.HIGH_SPEED_CHECK_DISTANCE, ModConfig.Detection.HIGH_SPEED_NEAR_MISS));

                    out.add(label("arrow-dodge.grp.detection.multidir"));
                    addAll(out, ModConfig.CrossDodge.OPTIONS);

                    out.add(label("arrow-dodge.grp.detection.path"));
                    addOne(out, ModConfig.Detection.PATH_THREAT_CHECK);

                    out.add(label("arrow-dodge.grp.detection.ml"));
                    addAll(out, List.of(
                            ModConfig.Detection.ML_SAMPLING, ModConfig.Detection.EXTRA_MODEL_DETECT,
                            ModConfig.Ml.MODEL, ModConfig.Ml.THREADS, ModConfig.Ml.EPOCHS,
                            ModConfig.Ml.LEARNING_RATE, ModConfig.Ml.HIDDEN_UNITS,
                            ModConfig.Ml.GPU_ACCEL, ModConfig.Ml.MERGE_WEIGHT));
                }
                case ASSIST -> {
                    out.add(label("arrow-dodge.grp.assist.priority"));
                    addAll(out, ModConfig.Arbitration.OPTIONS);

                    out.add(label("arrow-dodge.grp.assist.toggles"));
                    addAll(out, List.of(
                            ModConfig.AutoDodge.AUTO_DODGE, ModConfig.AutoDodge.GROUND_MOVE,
                            ModConfig.AutoDodge.ELYTRA_STEER,
                            ModConfig.Rocket.AUTO_ROCKET, ModConfig.Pearl.ENABLED,
                            ModConfig.Reflect.MODE, ModConfig.Elytra.LAUNCH));

                    out.add(label("arrow-dodge.grp.assist.common"));
                    addAll(out, List.of(
                            ModConfig.AutoDodge.DAMAGE_THRESHOLD, ModConfig.AutoDodge.DETECTION_WINDOW,
                            ModConfig.AutoDodge.MOVE_SPEED, ModConfig.AutoDodge.DODGE_COOLDOWN,
                            ModConfig.AutoDodge.DODGE_DURATION, ModConfig.AutoDodge.VIEW_CORRECT));

                    out.add(label("arrow-dodge.grp.assist.elytraWall"));
                    addAll(out, List.of(
                            ModConfig.Elytra.AVOID_WALLS, ModConfig.Elytra.SCAN_TICKS));

                    out.add(label("arrow-dodge.grp.assist.ground"));
                    addOne(out, ModConfig.AutoDodge.GROUND_MOVE);

                    out.add(label("arrow-dodge.grp.assist.elytraRocket"));
                    addAll(out, List.of(
                            ModConfig.AutoDodge.ELYTRA_STEER,
                            ModConfig.Rocket.AUTO_ROCKET, ModConfig.Rocket.ROCKET_ANGLE,
                            ModConfig.Rocket.ROCKET_COOLDOWN, ModConfig.Rocket.REQUIRE_THREAT,
                            ModConfig.Rocket.MIN_TICKS_TO_IMPACT, ModConfig.Rocket.USE_OFFHAND));

                    out.add(label("arrow-dodge.grp.assist.pearl"));
                    addAll(out, ModConfig.Pearl.OPTIONS);

                    out.add(label("arrow-dodge.grp.assist.reflect"));
                    addAll(out, ModConfig.Reflect.OPTIONS);

                    out.add(label("arrow-dodge.grp.assist.launch"));
                    addAll(out, List.of(
                            ModConfig.Elytra.LAUNCH, ModConfig.Elytra.LAUNCH_MIN_TICKS,
                            ModConfig.Elytra.LAUNCH_COOLDOWN, ModConfig.Elytra.LAUNCH_DURATION));
                }
                case LOGGING -> addAll(out, ModConfig.Logging.OPTIONS);
                case HOTKEYS -> addAll(out, ModConfig.Hotkeys.OPTIONS);
            }
            return out;
        }

        private static void addOne(List<ConfigOptionWrapper> out, IConfigBase c) {
            out.add(new ConfigOptionWrapper(c));
        }
    }

    public record ButtonListener(Tab tab, ConfigUi parent) implements IButtonActionListener {
        @Override
        public void actionPerformedWithButton(ButtonBase button, int mouseButton) {
            ConfigUi.tab = this.tab;
            this.parent.reset();
        }
    }
}
