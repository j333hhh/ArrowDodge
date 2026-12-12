package com.arrowdodge.config;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import fi.dy.masa.malilib.config.ConfigUtils;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.config.IConfigHandler;
import fi.dy.masa.malilib.config.options.*;
import fi.dy.masa.malilib.util.FileUtils;
import fi.dy.masa.malilib.util.JsonUtils;

import java.io.File;
import java.util.List;

/**
 * 模组全部配置，由 MaLiLib 驱动（注册、序列化、GUI）。
 * 分类按「箭矢躲避菜单.xlsx」重组为 显示 / 检测 / 辅助 / 热键 四大类，
 * 日志单列。序列化分类名保持稳定以兼容旧配置，GUI 侧由 {@link ConfigUi} 分组呈现。
 */
public class ModConfig implements IConfigHandler {
    private static final String CONFIG_FILE_NAME = "arrow-dodge.json";
    public static final ModConfig INSTANCE = new ModConfig();

    // ============ 检测类 ============
    public static class Detection {
        public static final ConfigBoolean ENABLED = new ConfigBoolean("enabled", true,
                "模组功能总开关：关闭后预警与所有躲避均不工作");
        public static final ConfigInteger SIMULATION_STEPS = new ConfigInteger("simulationSteps", 500, 0, 5000,
                "弹道模拟的最大步数，0 表示不限（Meteor: simulation-steps）");
        public static final ConfigDouble DISTANCE_CHECK = new ConfigDouble("distanceCheck", 0.5, 0.01, 5,
                "预测轨迹与目标距离小于此值视为命中（Meteor: distance-check）");
        public static final ConfigBoolean ALL_PROJECTILES = new ConfigBoolean("allProjectiles", false,
                "检测所有投掷物（火球/珍珠/药水/潜影弹等）；关闭则仅检测箭类");
        public static final ConfigBoolean IGNORE_OWN = new ConfigBoolean("ignoreOwn", true,
                "忽略自己发射的投掷物（Meteor: ignore-own）");
        public static final ConfigInteger SCAN_RADIUS = new ConfigInteger("scanRadius", 80, 16, 256,
                "扫描投掷物的半径（格）");
        public static final ConfigInteger MAX_PROJECTILES = new ConfigInteger("maxProjectiles", 64, 4, 512,
                "每 tick 最多模拟的投掷物数量，防止大量箭矢卡顿");
        public static final ConfigBoolean INFER_ENCHANTMENTS = new ConfigBoolean("inferEnchantments", true,
                "从发射者手持的弓/弩推断附魔（力量/穿透/多重）。\n"
                        + "1.21.11 箭矢不再同步发射武器，故采用推断；标签末尾 ? 表示推断值。");

        // —— 新功能：尝试躲避高速靠近玩家威胁 ——
        public static final ConfigBoolean HIGH_SPEED_THREAT = new ConfigBoolean("highSpeedThreat", true,
                "尝试躲避高速靠近玩家的威胁：为快速投掷物提前预警并按专用判定处理");
        public static final ConfigDouble HIGH_SPEED_SAFE_RANGE = new ConfigDouble("highSpeedSafeRange", 0.8, 0.0, 4.0,
                "高速威胁安全范围（格）：命中盒额外膨胀量，越大越早预警");
        public static final ConfigDouble HIGH_SPEED_CHECK_DISTANCE = new ConfigDouble("highSpeedCheckDistance", 24.0, 4.0, 80.0,
                "高速威胁判定距离（格）：仅对进入此距离的高速投掷物启用专用判定");
        public static final ConfigDouble HIGH_SPEED_NEAR_MISS = new ConfigDouble("highSpeedNearMiss", 3.5, 0.5, 16.0,
                "高速威胁擦身距离（格）：高速投掷物判为擦身而过的距离");

        // —— 新功能：躲避路径上的威胁判定 ——
        public static final ConfigBoolean PATH_THREAT_CHECK = new ConfigBoolean("pathThreatCheck", true,
                "躲避方向筛选时考虑玩家推进路径上遭遇的其他威胁，避开路径上有弹道的方");

        // —— 新功能：额外深度学习采样与模型判定 ——
        public static final ConfigBoolean ML_SAMPLING = new ConfigBoolean("mlSampling", false,
                "深度学习采样：记录投掷物发射方式与高速威胁特征，供主菜单「模型训练」生成模型");
        public static final ConfigBoolean EXTRA_MODEL_DETECT = new ConfigBoolean("extraModelDetect", false,
                "额外判定：使用已选模型对投掷物做附加命中判定，修正躲避方向");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                ENABLED, SIMULATION_STEPS, DISTANCE_CHECK, ALL_PROJECTILES,
                IGNORE_OWN, SCAN_RADIUS, MAX_PROJECTILES, INFER_ENCHANTMENTS,
                HIGH_SPEED_THREAT, HIGH_SPEED_SAFE_RANGE, HIGH_SPEED_CHECK_DISTANCE,
                HIGH_SPEED_NEAR_MISS, PATH_THREAT_CHECK, ML_SAMPLING, EXTRA_MODEL_DETECT);
    }

    // ============ 多方向决策 ============
    public static class CrossDodge {
        public static final ConfigBoolean ENABLED = new ConfigBoolean("crossDodge", true,
                "多方向决策：综合所有来袭投掷物，选出能同时避开的多向躲避方向");
        public static final ConfigInteger CANDIDATES = new ConfigInteger("dodgeCandidates", 24, 8, 72,
                "最多方向：候选躲避方向采样数量（越多越精细，越耗性能）");
        public static final ConfigInteger LOOKAHEAD_TICKS = new ConfigInteger("lookaheadTicks", 30, 10, 120,
                "综合决策时向前预测的 tick 数");
        public static final ConfigDouble SAFE_MARGIN = new ConfigDouble("safeMargin", 0.6, 0.1, 3.0,
                "判定安全方向时玩家与弹道的最小水平间距（格）");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                ENABLED, CANDIDATES, LOOKAHEAD_TICKS, SAFE_MARGIN);
    }

    // ============ 显示类 ============
    public static class Hud {
        // 显示总开关（抛弃动作栏：默认仅自由 HUD 面板）
        public static final ConfigBoolean HUD_ENABLED = new ConfigBoolean("hudEnabled", true,
                "显示总开关：关闭后不显示任何预警信息（本版本以自由 HUD 面板为主，已抛弃动作栏）");
        public static final ConfigOptionList HUD_MODE = new ConfigOptionList("hudMode", HudMode.OVERLAY,
                "信息显示方式（动作栏兼容旧配置，推荐使用自由 HUD）");
        public static final ConfigInteger HUD_X = new ConfigInteger("hudX", 12, 0, 2000,
                "横坐标（像素，相对屏幕左上角）");
        public static final ConfigInteger HUD_Y = new ConfigInteger("hudY", 12, 0, 2000,
                "纵坐标（像素，相对屏幕左上角）");
        public static final ConfigDouble HUD_SCALE = new ConfigDouble("hudScale", 1.0, 0.5, 2.5,
                "整体缩放");
        public static final ConfigBoolean HUD_BACKGROUND = new ConfigBoolean("hudBackground", true,
                "绘制背景板");
        public static final ConfigColor HUD_BG_COLOR = new ConfigColor("hudBgColor", "#AA000000",
                "背景颜色（#AARRGGBB）");
        public static final ConfigColor HUD_TEXT_COLOR = new ConfigColor("hudTextColor", "#FFFFFFFF",
                "正文颜色（#AARRGGBB）");
        public static final ConfigColor HUD_ACCENT_COLOR = new ConfigColor("hudAccentColor", "#FFFF5544",
                "强调颜色（敌人/扣血/紧急），#AARRGGBB");
        public static final ConfigOptionList HUD_ALIGN = new ConfigOptionList("hudAlign", HudAlign.LEFT,
                "文本对齐方式");
        public static final ConfigInteger HUD_LINE_GAP = new ConfigInteger("hudLineGap", 2, 0, 12,
                "行间距（像素）");

        // 信息显示列表
        public static final ConfigBoolean HUD_SHOW_TITLE = new ConfigBoolean("hudShowTitle", true,
                "显示标题行");
        public static final ConfigBoolean HUD_SHOW_ENEMY = new ConfigBoolean("hudShowEnemy", true,
                "显示敌人名称与投掷物来源");
        public static final ConfigBoolean HUD_SHOW_KIND = new ConfigBoolean("hudShowKind", true,
                "显示投掷物类别与推断附魔");
        public static final ConfigBoolean HUD_SHOW_DAMAGE = new ConfigBoolean("hudShowDamage", true,
                "显示预计扣血（心）");
        public static final ConfigBoolean HUD_SHOW_TIME = new ConfigBoolean("hudShowTime", true,
                "显示预计命中时间（秒/tick）");
        public static final ConfigBoolean HUD_SHOW_DISTANCE = new ConfigBoolean("hudShowDistance", true,
                "显示投掷物当前距离");
        public static final ConfigBoolean HUD_SHOW_DIRECTION = new ConfigBoolean("hudShowDirection", true,
                "显示来向方位与建议躲避方向");
        public static final ConfigBoolean HUD_SHOW_COUNT = new ConfigBoolean("hudShowCount", true,
                "显示当前威胁数量");
        public static final ConfigBoolean HUD_SHOW_EVENTS = new ConfigBoolean("hudShowEvents", true,
                "显示累计擦身/命中/闪避事件次数");
        public static final ConfigBoolean SHOW_SELF = new ConfigBoolean("showSelf", false,
                "是否对自身发射的投掷物也显示提示");
        public static final ConfigInteger ACTIONBAR_LINGER = new ConfigInteger("actionbarLinger", 40, 20, 60,
                "威胁消失后提示继续显示的 tick 数（20=1秒，60=3秒）");

        // 建议转向显示总开关
        public static final ConfigBoolean SUGGESTION_ENABLED = new ConfigBoolean("suggestionEnabled", true,
                "建议转向显示总开关：控制圆点与边缘箭头两类方向指示");
        // 圆点
        public static final ConfigBoolean SHOW_DOT = new ConfigBoolean("showDot", true,
                "建议方向在屏幕内时，显示圆点指示");
        public static final ConfigOptionList DOT_SHAPE = new ConfigOptionList("dotShape", DotShape.CIRCLE,
                "圆点形状");
        public static final ConfigInteger DOT_SIZE = new ConfigInteger("dotSize", 10, 2, 64,
                "圆点大小（像素，半径）");
        public static final ConfigInteger DOT_BORDER_WIDTH = new ConfigInteger("dotBorderWidth", 2, 0, 16,
                "圆点边框宽度");
        public static final ConfigColor DOT_FILL_COLOR = new ConfigColor("dotFillColor", "#80FF4400",
                "圆点填充颜色（#AARRGGBB）");
        public static final ConfigColor DOT_BORDER_COLOR = new ConfigColor("dotBorderColor", "#FFFFFFFF",
                "圆点边框颜色（#AARRGGBB）");
        public static final ConfigBoolean DOT_FILL_ENABLED = new ConfigBoolean("dotFillEnabled", true,
                "是否绘制圆点填充");
        public static final ConfigInteger MAX_INDICATORS = new ConfigInteger("maxIndicators", 3, 1, 8,
                "最多同时显示的躲避方向指示数量");
        // 箭头
        public static final ConfigBoolean SHOW_EDGE_ARROW = new ConfigBoolean("showEdgeArrow", true,
                "建议方向在屏幕外时，显示边缘箭头");
        public static final ConfigInteger ARROW_SIZE = new ConfigInteger("arrowSize", 9, 3, 40,
                "边缘箭头大小（像素，约等于半宽）");
        public static final ConfigInteger ARROW_DISTANCE = new ConfigInteger("arrowDistance", 42, 10, 250,
                "箭头与准星的距离（像素半径）");
        public static final ConfigColor ARROW_COLOR = new ConfigColor("arrowColor", "#FFFF5522",
                "边缘箭头颜色（#AARRGGBB）");
        // 准星
        public static final ConfigBoolean CROSSHAIR_COLOR = new ConfigBoolean("crosshairColor", true,
                "被玩家/敌对生物瞄准时准星变色");
        public static final ConfigColor CROSSHAIR_THREAT_COLOR = new ConfigColor("crosshairThreatColor", "#FFFF3333",
                "准星颜色（#AARRGGBB）");
        public static final ConfigInteger CROSSHAIR_SIZE = new ConfigInteger("crosshairSize", 15, 5, 40,
                "变色准星的尺寸（像素）");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                HUD_ENABLED, HUD_MODE, HUD_X, HUD_Y, HUD_SCALE, HUD_BACKGROUND, HUD_BG_COLOR,
                HUD_TEXT_COLOR, HUD_ACCENT_COLOR, HUD_ALIGN, HUD_LINE_GAP,
                HUD_SHOW_TITLE, HUD_SHOW_ENEMY, HUD_SHOW_KIND, HUD_SHOW_DAMAGE,
                HUD_SHOW_TIME, HUD_SHOW_DISTANCE, HUD_SHOW_DIRECTION, HUD_SHOW_COUNT,
                HUD_SHOW_EVENTS, SHOW_SELF, ACTIONBAR_LINGER,
                SUGGESTION_ENABLED, SHOW_DOT, DOT_SHAPE, DOT_SIZE, DOT_BORDER_WIDTH,
                DOT_FILL_COLOR, DOT_BORDER_COLOR, DOT_FILL_ENABLED, MAX_INDICATORS,
                SHOW_EDGE_ARROW, ARROW_SIZE, ARROW_DISTANCE, ARROW_COLOR,
                CROSSHAIR_COLOR, CROSSHAIR_THREAT_COLOR, CROSSHAIR_SIZE);
    }

    // ============ 连续威胁事件（擦身/命中/闪避） ============
    public static class Alert {
        public static final ConfigBoolean ENABLED = new ConfigBoolean("alertEnabled", true,
                "连续事件总开关：统计擦身/命中/闪避，达到次数后持续显示敌方信息与命中时间");
        public static final ConfigInteger THRESHOLD = new ConfigInteger("alertThreshold", 3, 1, 20,
                "累计事件达到此次数后触发持续提示");
        public static final ConfigInteger WINDOW = new ConfigInteger("alertWindow", 600, 100, 6000,
                "事件统计时间窗口（tick，600=30秒）");
        public static final ConfigDouble NEAR_MISS_DISTANCE = new ConfigDouble("nearMissDistance", 3.0, 0.5, 16.0,
                "擦身判定：投掷物轨迹离玩家小于此距离（格）");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                ENABLED, THRESHOLD, WINDOW, NEAR_MISS_DISTANCE);
    }

    // ============ 烟花自动加速 ============
    public static class Rocket {
        public static final ConfigBoolean AUTO_ROCKET = new ConfigBoolean("autoRocket", false,
                "烟花加速总开关：视角对准建议方向且有威胁时自动使用烟花火箭");
        public static final ConfigDouble ROCKET_ANGLE = new ConfigDouble("rocketAngle", 15.0, 1.0, 90.0,
                "视角与建议方向夹角小于此角度（度）才触发烟花");
        public static final ConfigInteger ROCKET_COOLDOWN = new ConfigInteger("rocketCooldown", 10, 0, 200,
                "两次烟花之间的最小间隔（tick）");
        public static final ConfigBoolean REQUIRE_THREAT = new ConfigBoolean("requireThreat", true,
                "必须存在会命中自己的投掷物才触发");
        public static final ConfigInteger MIN_TICKS_TO_IMPACT = new ConfigInteger("minTicksToImpact", 2, 0, 100,
                "命中倒计时大于此值才放烟花（避免贴脸无效推进）");
        public static final ConfigBoolean USE_OFFHAND = new ConfigBoolean("useOffhand", false,
                "优先使用副手的烟花火箭");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                AUTO_ROCKET, ROCKET_ANGLE, ROCKET_COOLDOWN, REQUIRE_THREAT,
                MIN_TICKS_TO_IMPACT, USE_OFFHAND);
    }

    // ============ 自动躲避共用设置 ============
    public static class AutoDodge {
        public static final ConfigBoolean AUTO_DODGE = new ConfigBoolean("autoDodge", false,
                "自动躲避总开关：预测命中或实际掉血时自动接管视角与移动进行躲避");
        public static final ConfigDouble DAMAGE_THRESHOLD = new ConfigDouble("damageThreshold", 1.0, 0.5, 10.0,
                "短时间内掉血超过此值（心）时触发接管");
        public static final ConfigInteger DETECTION_WINDOW = new ConfigInteger("detectionWindow", 20, 1, 200,
                "统计掉血/触发预判的时间窗口（tick）");
        public static final ConfigDouble MOVE_SPEED = new ConfigDouble("moveSpeed", 1.0, 0.01, 5.0,
                "候选躲避方向评分时使用的推进速度（格/tick）");
        public static final ConfigInteger DODGE_COOLDOWN = new ConfigInteger("dodgeCooldown", 10, 0, 200,
                "两次自动躲避之间的冷却（tick）");
        public static final ConfigInteger DODGE_DURATION = new ConfigInteger("dodgeDuration", 16, 4, 100,
                "单次躲避持续注入 WASD 的 tick 数");
        public static final ConfigDouble VIEW_CORRECT = new ConfigDouble("viewCorrect", 0.35, 0.05, 1.0,
                "每 tick 视角向安全方向纠正的比例（0-1）");
        public static final ConfigBoolean GROUND_MOVE = new ConfigBoolean("groundMove", false,
                "地面躲避开关：仅在地面触发，注入 WASD 前进 + 视角纠正（不注入速度、不发包）");
        public static final ConfigBoolean ELYTRA_STEER = new ConfigBoolean("elytraSteer", false,
                "鞘翅转向开关：仅在展开鞘翅飞行时触发，转向综合安全方向");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                AUTO_DODGE, DAMAGE_THRESHOLD, DETECTION_WINDOW, MOVE_SPEED,
                DODGE_COOLDOWN, DODGE_DURATION, VIEW_CORRECT, GROUND_MOVE, ELYTRA_STEER);
    }

    // ============ 多动作仲裁（优先级 / 同时触发） ============
    public static class Arbitration {
        public static final ConfigOptionList MODE = new ConfigOptionList("dodgeMode", DodgeMode.PRIORITY,
                "多项躲避同时就绪时：按优先级互斥 / 同时触发");
        public static final ConfigInteger PRIORITY_PEARL = new ConfigInteger("priorityPearl", 1, 0, 9,
                "珍珠躲避优先级（0=按菜单顺序，数字越小越优先）");
        public static final ConfigInteger PRIORITY_REFLECT = new ConfigInteger("priorityReflect", 2, 0, 9,
                "反弹躲避优先级（0=按菜单顺序）");
        public static final ConfigInteger PRIORITY_LAUNCH = new ConfigInteger("priorityLaunch", 3, 0, 9,
                "鞘翅起飞优先级（0=按菜单顺序）");
        public static final ConfigInteger PRIORITY_STEER = new ConfigInteger("prioritySteer", 4, 0, 9,
                "鞘翅转向优先级（0=按菜单顺序）");
        public static final ConfigInteger PRIORITY_GROUND = new ConfigInteger("priorityGround", 5, 0, 9,
                "地面躲避优先级（0=按菜单顺序）");
        public static final ConfigInteger PRIORITY_ROCKET = new ConfigInteger("priorityRocket", 7, 0, 9,
                "烟花加速优先级（0=按菜单顺序）");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                MODE, PRIORITY_PEARL, PRIORITY_REFLECT, PRIORITY_LAUNCH,
                PRIORITY_STEER, PRIORITY_GROUND, PRIORITY_ROCKET);
    }

    // ============ 可反弹投掷物 ============
    public static class Reflect {
        public static final ConfigOptionList MODE = new ConfigOptionList("reflectMode", ReflectMode.DODGE,
                "可反弹投掷物的应对方式：躲避 / 反弹 / 两者 / 关闭");
        public static final ConfigDouble MAX_ANGLE = new ConfigDouble("reflectAngle", 25.0, 1.0, 90.0,
                "投掷物来向与视线夹角小于此值（度）才尝试反弹");
        public static final ConfigInteger MIN_TICKS_TO_IMPACT = new ConfigInteger("reflectMinTicks", 3, 1, 100,
                "命中倒计时大于此值才反弹");
        public static final ConfigInteger REFLECT_COOLDOWN = new ConfigInteger("reflectCooldown", 8, 0, 200,
                "两次反弹之间的最小间隔（tick）");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                MODE, MAX_ANGLE, MIN_TICKS_TO_IMPACT, REFLECT_COOLDOWN);
    }

    // ============ 末影珍珠瞬移躲避 ============
    public static class Pearl {
        public static final ConfigBoolean ENABLED = new ConfigBoolean("pearlDodge", false,
                "威胁临近且背包有末影珍珠时，向安全方向投掷珍珠瞬移躲避");
        public static final ConfigInteger MIN_TICKS_TO_IMPACT = new ConfigInteger("pearlMinTicks", 8, 2, 100,
                "命中倒计时大于此值才投珍珠（珍珠有飞行+传送延迟）");
        public static final ConfigInteger COOLDOWN = new ConfigInteger("pearlCooldown", 60, 20, 400,
                "两次珍珠躲避之间的冷却（tick）");
        public static final ConfigBoolean USE_OFFHAND = new ConfigBoolean("pearlOffhand", false,
                "优先使用副手的末影珍珠");
        public static final ConfigBoolean AVOID_WALL_LANDING = new ConfigBoolean("pearlAvoidWall", true,
                "投掷前检查预计落点是否安全，避免落在墙内/空中");
        public static final ConfigBoolean PITCH_AIM = new ConfigBoolean("pearlPitchAim", true,
                "计算视角仰角，使珍珠以最快速度命中安全地形完成传送（推荐开启）");
        public static final ConfigInteger PITCH_SEARCH_STEP = new ConfigInteger("pearlPitchStep", 5, 1, 15,
                "仰角搜索步长（度，越小越精细越耗性能）");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                ENABLED, MIN_TICKS_TO_IMPACT, COOLDOWN, USE_OFFHAND,
                AVOID_WALL_LANDING, PITCH_AIM, PITCH_SEARCH_STEP);
    }

    // ============ 鞘翅防撞墙 / 地面起飞 ============
    public static class Elytra {
        public static final ConfigBoolean AVOID_WALLS = new ConfigBoolean("elytraAvoidWalls", true,
                "鞘翅飞行躲避时，预测前方路径并检查是否有墙");
        public static final ConfigInteger SCAN_TICKS = new ConfigInteger("elytraWallScanTicks", 20, 5, 100,
                "向前检查撞墙的 tick 数");
        public static final ConfigBoolean LAUNCH = new ConfigBoolean("elytraLaunch", false,
                "地面起飞躲避：地面威胁临近时跳跃并展开已有鞘翅起飞（不会自动装备鞘翅）");
        public static final ConfigInteger LAUNCH_MIN_TICKS = new ConfigInteger("elytraLaunchMinTicks", 8, 2, 60,
                "命中倒计时大于此值才起飞（起飞+爬升需要时间）");
        public static final ConfigInteger LAUNCH_COOLDOWN = new ConfigInteger("elytraLaunchCooldown", 100, 20, 400,
                "两次鞘翅起飞之间的冷却（tick）");
        public static final ConfigInteger LAUNCH_DURATION = new ConfigInteger("elytraLaunchDuration", 24, 8, 120,
                "起飞后持续转向躲避的 tick 数");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                AVOID_WALLS, SCAN_TICKS, LAUNCH, LAUNCH_MIN_TICKS, LAUNCH_COOLDOWN, LAUNCH_DURATION);
    }

    // ============ 模型训练（主菜单多人游戏右侧训练界面） ============
    public static class Ml {
        public static final ConfigString MODEL = new ConfigString("mlModel", "default",
                "当前使用的模型文件名（位于 config/arrow-dodge/models/，不含扩展名）");
        public static final ConfigInteger THREADS = new ConfigInteger("mlThreads", 0, 0, 32,
                "训练并行线程数（0=自动，使用全部可用核心，用于加速）");
        public static final ConfigInteger EPOCHS = new ConfigInteger("mlEpochs", 200, 10, 5000,
                "训练轮数（越大越精确、耗时越长）");
        public static final ConfigDouble LEARNING_RATE = new ConfigDouble("mlLearningRate", 0.05, 0.001, 1.0,
                "学习率");
        public static final ConfigInteger HIDDEN_UNITS = new ConfigInteger("mlHiddenUnits", 12, 4, 64,
                "隐藏层神经元数量");
        public static final ConfigBoolean GPU_ACCEL = new ConfigBoolean("mlGpuAccel", true,
                "加速训练：启用并行计算（支持时用 OpenCL GPU，否则多线程 CPU 并行）");
        public static final ConfigDouble MERGE_WEIGHT = new ConfigDouble("mlMergeWeight", 0.5, 0.0, 1.0,
                "模型合并时第一个模型的权重（0-1）");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                MODEL, THREADS, EPOCHS, LEARNING_RATE, HIDDEN_UNITS, GPU_ACCEL, MERGE_WEIGHT);
    }

    // ============ 飞行日志（同步保留） ============
    public static class Logging {
        public static final ConfigBoolean RECORD_FLIGHTS = new ConfigBoolean("recordFlights", false,
                "开始录制：仅把触发过躲避的投掷物写入 config/arrow-dodge/flights/。\n"
                        + "关闭本开关即结束写入。");
        public static final ConfigBoolean LOG_TRAJECTORY = new ConfigBoolean("logTrajectory", true,
                "是否记录逐 tick 详细轨迹点（关闭则只记摘要，日志更小）");
        public static final ConfigInteger STALE_TICKS = new ConfigInteger("logStaleTicks", 20, 5, 200,
                "投掷物消失多少 tick 后判定该次飞行结束并落盘");
        public static final ConfigInteger TELEMETRY_INTERVAL = new ConfigInteger("telemetryInterval", 4, 1, 20,
                "遥测采样间隔（tick）。越大越省性能，日志时间点越稀疏");
        public static final ConfigInteger SAMPLE_INTERVAL = new ConfigInteger("logSampleInterval", 2, 1, 20,
                "每个投掷物轨迹采样间隔（tick）。越大日志越小、越省性能");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                RECORD_FLIGHTS, LOG_TRAJECTORY, STALE_TICKS, TELEMETRY_INTERVAL, SAMPLE_INTERVAL);
    }

    // ============ 热键（不做改动） ============
    public static class Hotkeys {
        public static final ConfigHotkey OPEN_GUI = new ConfigHotkey("openGui", "R,C",
                "打开本模组配置界面（MaLiLib GUI）");
        public static final ConfigHotkey TOGGLE_AUTO_DODGE = new ConfigHotkey("toggleAutoDodge", "",
                "切换自动躲避开关");

        public static final ImmutableList<IConfigBase> OPTIONS = ImmutableList.<IConfigBase>of(
                OPEN_GUI, TOGGLE_AUTO_DODGE);
    }

    /** 序列化分类（FlightLogger 文件头会写入全部配置快照） */
    public record Category(String name, List<IConfigBase> options) {}

    public static final List<Category> CATEGORIES = ImmutableList.of(
            new Category("Detection", Detection.OPTIONS),
            new Category("CrossDodge", CrossDodge.OPTIONS),
            new Category("Hud", Hud.OPTIONS),
            new Category("Alert", Alert.OPTIONS),
            new Category("Rocket", Rocket.OPTIONS),
            new Category("AutoDodge", AutoDodge.OPTIONS),
            new Category("Arbitration", Arbitration.OPTIONS),
            new Category("Reflect", Reflect.OPTIONS),
            new Category("Pearl", Pearl.OPTIONS),
            new Category("Elytra", Elytra.OPTIONS),
            new Category("Ml", Ml.OPTIONS),
            new Category("Logging", Logging.OPTIONS),
            new Category("Hotkeys", Hotkeys.OPTIONS));

    private static final ImmutableList<IConfigBase> ALL_OPTIONS = buildAllOptions();

    private static ImmutableList<IConfigBase> buildAllOptions() {
        ImmutableList.Builder<IConfigBase> b = ImmutableList.builder();
        for (Category c : CATEGORIES) b.addAll(c.options());
        return b.build();
    }

    public static ImmutableList<IConfigBase> getAllOptions() {
        return ALL_OPTIONS;
    }

    // ============ IConfigHandler 实现 ============
    @Override
    public void load() {
        loadFromFile();
    }

    @Override
    public void save() {
        saveToFile();
    }

    @Override
    public void onConfigsChanged() {
        saveToFile();
        loadFromFile();
    }

    private static void loadFromFile() {
        File configFile = FileUtils.getConfigDirectory().resolve(CONFIG_FILE_NAME).toFile();
        if (configFile.exists() && configFile.isFile() && configFile.canRead()) {
            JsonElement element = JsonUtils.parseJsonFile(configFile);
            if (element != null && element.isJsonObject()) {
                readAll(element.getAsJsonObject());
            }
        }
    }

    private static void readAll(JsonObject root) {
        ConfigUtils.readConfigBase(root, "Detection", Detection.OPTIONS);
        ConfigUtils.readConfigBase(root, "CrossDodge", CrossDodge.OPTIONS);
        ConfigUtils.readConfigBase(root, "Hud", Hud.OPTIONS);
        ConfigUtils.readConfigBase(root, "Alert", Alert.OPTIONS);
        ConfigUtils.readConfigBase(root, "Rocket", Rocket.OPTIONS);
        ConfigUtils.readConfigBase(root, "AutoDodge", AutoDodge.OPTIONS);
        ConfigUtils.readConfigBase(root, "Arbitration", Arbitration.OPTIONS);
        ConfigUtils.readConfigBase(root, "Reflect", Reflect.OPTIONS);
        ConfigUtils.readConfigBase(root, "Pearl", Pearl.OPTIONS);
        ConfigUtils.readConfigBase(root, "Elytra", Elytra.OPTIONS);
        ConfigUtils.readConfigBase(root, "Ml", Ml.OPTIONS);
        ConfigUtils.readConfigBase(root, "Logging", Logging.OPTIONS);
        ConfigUtils.readHotkeys(root, "Hotkeys", ImmutableList.of(
                Hotkeys.OPEN_GUI, Hotkeys.TOGGLE_AUTO_DODGE));
    }

    private static void saveToFile() {
        File dir = FileUtils.getConfigDirectory().toFile();
        if ((dir.exists() && dir.isDirectory()) || dir.mkdirs()) {
            JsonObject root = new JsonObject();
            ConfigUtils.writeConfigBase(root, "Detection", Detection.OPTIONS);
            ConfigUtils.writeConfigBase(root, "CrossDodge", CrossDodge.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Hud", Hud.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Alert", Alert.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Rocket", Rocket.OPTIONS);
            ConfigUtils.writeConfigBase(root, "AutoDodge", AutoDodge.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Arbitration", Arbitration.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Reflect", Reflect.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Pearl", Pearl.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Elytra", Elytra.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Ml", Ml.OPTIONS);
            ConfigUtils.writeConfigBase(root, "Logging", Logging.OPTIONS);
            ConfigUtils.writeHotkeys(root, "Hotkeys", ImmutableList.of(
                    Hotkeys.OPEN_GUI, Hotkeys.TOGGLE_AUTO_DODGE));
            JsonUtils.writeJsonToFile(root, new File(dir, CONFIG_FILE_NAME));
        }
    }
}
