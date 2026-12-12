package com.arrowdodge.config;

import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.util.StringUtils;

import java.util.Map;

/**
 * 配置界面中文化：MaLiLib 默认用内部键名作为 GUI 显示名。
 * 这里按当前语言把显示名与注释替换成翻译值；名称按「箭矢躲避菜单.xlsx」精简，
 * 去掉同组内的重复前缀（如 圆点/箭头/HUD）与冗余后缀（如 总开关/设置）。
 * 语言包缺失时回退到下方中文名 / 代码内已有注释。
 */
public final class ConfigI18n {
    private ConfigI18n() {}

    private static final Map<String, String> NAMES = Map.ofEntries(
            // 检测
            Map.entry("enabled", "启用"),
            Map.entry("simulationSteps", "模拟步数"),
            Map.entry("distanceCheck", "命中距离"),
            Map.entry("allProjectiles", "全部投掷物"),
            Map.entry("ignoreOwn", "忽略自身"),
            Map.entry("scanRadius", "扫描半径"),
            Map.entry("maxProjectiles", "数量上限"),
            Map.entry("inferEnchantments", "附魔推断"),
            Map.entry("highSpeedThreat", "高速威胁躲避"),
            Map.entry("highSpeedSafeRange", "安全范围"),
            Map.entry("highSpeedCheckDistance", "判定距离"),
            Map.entry("highSpeedNearMiss", "擦身距离"),
            Map.entry("pathThreatCheck", "路径威胁判定"),
            Map.entry("mlSampling", "深度学习采样"),
            Map.entry("extraModelDetect", "额外模型判定"),
            // 多方向
            Map.entry("crossDodge", "多方向决策"),
            Map.entry("dodgeCandidates", "最多方向"),
            Map.entry("lookaheadTicks", "预测步数"),
            Map.entry("safeMargin", "安全间距"),
            // 显示
            Map.entry("hudEnabled", "显示"),
            Map.entry("hudMode", "显示方式"),
            Map.entry("hudX", "横坐标"),
            Map.entry("hudY", "纵坐标"),
            Map.entry("hudScale", "缩放"),
            Map.entry("hudBackground", "背景"),
            Map.entry("hudBgColor", "背景色"),
            Map.entry("hudTextColor", "文字色"),
            Map.entry("hudAccentColor", "强调色"),
            Map.entry("hudAlign", "对齐"),
            Map.entry("hudLineGap", "行间距"),
            Map.entry("hudShowTitle", "标题"),
            Map.entry("hudShowEnemy", "敌人"),
            Map.entry("hudShowKind", "弹体"),
            Map.entry("hudShowDamage", "扣血"),
            Map.entry("hudShowTime", "命中时间"),
            Map.entry("hudShowDistance", "距离"),
            Map.entry("hudShowDirection", "来向与躲避"),
            Map.entry("hudShowCount", "威胁数"),
            Map.entry("hudShowEvents", "事件统计"),
            Map.entry("showSelf", "自身投掷物"),
            Map.entry("actionbarLinger", "提示保留"),
            Map.entry("suggestionEnabled", "建议转向"),
            Map.entry("showDot", "圆点"),
            Map.entry("dotShape", "形状"),
            Map.entry("dotSize", "大小"),
            Map.entry("dotBorderWidth", "边框宽"),
            Map.entry("dotFillColor", "填充色"),
            Map.entry("dotBorderColor", "边框色"),
            Map.entry("dotFillEnabled", "填充"),
            Map.entry("maxIndicators", "指示上限"),
            Map.entry("showEdgeArrow", "箭头"),
            Map.entry("arrowSize", "大小"),
            Map.entry("arrowDistance", "与准星距离"),
            Map.entry("arrowColor", "颜色"),
            Map.entry("crosshairColor", "准星变色"),
            Map.entry("crosshairThreatColor", "准星颜色"),
            Map.entry("crosshairSize", "准星尺寸"),
            // 连续事件
            Map.entry("alertEnabled", "连续事件提示"),
            Map.entry("alertThreshold", "触发次数"),
            Map.entry("alertWindow", "统计窗口"),
            Map.entry("nearMissDistance", "擦身距离"),
            // 烟花
            Map.entry("autoRocket", "烟花加速"),
            Map.entry("rocketAngle", "触发夹角"),
            Map.entry("rocketCooldown", "冷却"),
            Map.entry("requireThreat", "需存在威胁"),
            Map.entry("minTicksToImpact", "最小命中倒计时"),
            Map.entry("useOffhand", "优先副手"),
            // 躲避共用
            Map.entry("autoDodge", "自动躲避"),
            Map.entry("damageThreshold", "掉血阈值"),
            Map.entry("detectionWindow", "检测窗口"),
            Map.entry("moveSpeed", "评分速度"),
            Map.entry("dodgeCooldown", "冷却"),
            Map.entry("dodgeDuration", "持续时间"),
            Map.entry("viewCorrect", "视角纠正"),
            Map.entry("groundMove", "地面躲避"),
            Map.entry("elytraSteer", "鞘翅转向"),
            // 仲裁
            Map.entry("dodgeMode", "仲裁模式"),
            Map.entry("priorityPearl", "珍珠"),
            Map.entry("priorityReflect", "反弹"),
            Map.entry("priorityLaunch", "起飞"),
            Map.entry("prioritySteer", "转向"),
            Map.entry("priorityGround", "地面"),
            Map.entry("priorityRocket", "烟花"),
            // 反弹
            Map.entry("reflectMode", "应对方式"),
            Map.entry("reflectAngle", "反弹夹角"),
            Map.entry("reflectMinTicks", "最小倒计时"),
            Map.entry("reflectCooldown", "冷却"),
            // 珍珠
            Map.entry("pearlDodge", "珍珠躲避"),
            Map.entry("pearlMinTicks", "最小倒计时"),
            Map.entry("pearlCooldown", "冷却"),
            Map.entry("pearlOffhand", "优先副手"),
            Map.entry("pearlAvoidWall", "落点检查"),
            Map.entry("pearlPitchAim", "仰角计算"),
            Map.entry("pearlPitchStep", "仰角步长"),
            // 鞘翅
            Map.entry("elytraAvoidWalls", "防撞墙"),
            Map.entry("elytraWallScanTicks", "检查步数"),
            Map.entry("elytraLaunch", "地面起飞"),
            Map.entry("elytraLaunchMinTicks", "起飞倒计时"),
            Map.entry("elytraLaunchCooldown", "起飞冷却"),
            Map.entry("elytraLaunchDuration", "起飞时长"),
            // 模型
            Map.entry("mlModel", "当前模型"),
            Map.entry("mlThreads", "并行线程"),
            Map.entry("mlEpochs", "训练轮数"),
            Map.entry("mlLearningRate", "学习率"),
            Map.entry("mlHiddenUnits", "隐藏单元"),
            Map.entry("mlGpuAccel", "加速训练"),
            Map.entry("mlMergeWeight", "合并权重"),
            // 日志
            Map.entry("recordFlights", "开始录制"),
            Map.entry("logTrajectory", "详细轨迹"),
            Map.entry("logStaleTicks", "结束判定"),
            Map.entry("telemetryInterval", "遥测间隔"),
            Map.entry("logSampleInterval", "采样间隔"),
            // 热键
            Map.entry("openGui", "打开配置"),
            Map.entry("toggleAutoDodge", "切换自动躲避")
    );

    /** 在配置界面初始化时调用，按当前语言刷新所有配置项的显示名与注释 */
    public static void apply() {
        for (IConfigBase config : ModConfig.getAllOptions()) {
            String name = config.getName();
            String fallback = NAMES.getOrDefault(name, config.getPrettyName());
            config.setTranslatedName(StringUtils.getTranslatedOrFallback(
                    "arrow-dodge.config." + name, fallback));
            config.setComment(StringUtils.getTranslatedOrFallback(
                    "arrow-dodge.comment." + name, config.getComment()));
        }
    }
}
