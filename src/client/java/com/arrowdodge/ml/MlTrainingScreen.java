package com.arrowdodge.ml;

import com.arrowdodge.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 模型训练界面（从主菜单多人游戏右侧按钮进入）。
 * 功能：查看训练集样本数、用多份记录训练模型、选择当前模型、合并两个模型、加速模式显示。
 * 训练在后台线程执行，不阻塞渲染线程，避免 Windows 端点击训练造成卡顿/崩溃。
 */
public class MlTrainingScreen extends Screen {
    private Screen parent;
    private EditBox nameBox;
    private EditBox mergeA, mergeB;
    private String status = "";
    private Button statusBtn;

    public MlTrainingScreen(Screen parent) {
        super(Component.literal("箭矢躲避 - 模型训练"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = 40;

        // 当前状态（磁盘扫描放到按钮外，但列表可能较大，加异常保护由 MlRegistry 内部处理）
        int samples = MlRegistry.sampleCount();
        List<String> models = MlRegistry.models();
        String accel = MlGpu.accelLabel(ModConfig.Ml.GPU_ACCEL.getBooleanValue());
        this.addRenderableWidget(Button.builder(
                        Component.literal("训练集: " + samples + " 条 | 模型: " + models.size() + " 个 | 加速: " + accel),
                        b -> {})
                .pos(cx - 160, y).size(320, 20).build());
        y += 30;

        // 模型名输入
        this.addRenderableWidget(Button.builder(Component.literal("模型名:"), b -> {}).pos(cx - 160, y + 4).size(60, 20).build());
        nameBox = new EditBox(this.font, cx - 92, y, 130, 20, Component.literal("模型名"));
        nameBox.setMaxLength(64);
        nameBox.setValue(ModConfig.Ml.MODEL.getStringValue().isEmpty() ? "trained" : ModConfig.Ml.MODEL.getStringValue());
        this.addRenderableWidget(nameBox);
        Button trainBtn = this.addRenderableWidget(Button.builder(Component.literal("训练模型"), b -> doTrain())
                .pos(cx + 46, y).size(114, 20).build());
        trainBtn.active = !MlRegistry.isTraining();
        y += 30;

        // 选择模型
        this.addRenderableWidget(Button.builder(Component.literal("选择为当前模型"), b -> doSelect())
                .pos(cx - 160, y).size(150, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("刷新列表"), b -> refresh())
                .pos(cx - 4, y).size(156, 20).build());
        y += 24;
        for (int i = 0; i < Math.min(8, models.size()); i++) {
            String m = models.get(i);
            final String mn = m;
            this.addRenderableWidget(Button.builder(Component.literal("· " + m), b -> nameBox.setValue(mn))
                    .pos(cx - 160, y).size(150, 18).build());
            y += 20;
        }
        y += 6;

        // 合并
        this.addRenderableWidget(Button.builder(Component.literal("合并 A:"), b -> {}).pos(cx - 160, y + 4).size(50, 20).build());
        mergeA = new EditBox(this.font, cx - 104, y, 70, 20, Component.literal("A"));
        mergeA.setMaxLength(64);
        mergeA.setValue(models.size() > 0 ? models.get(0) : "a");
        this.addRenderableWidget(mergeA);
        this.addRenderableWidget(Button.builder(Component.literal("B:"), b -> {}).pos(cx - 28, y + 4).size(24, 20).build());
        mergeB = new EditBox(this.font, cx, y, 70, 20, Component.literal("B"));
        mergeB.setMaxLength(64);
        mergeB.setValue(models.size() > 1 ? models.get(1) : "b");
        this.addRenderableWidget(mergeB);
        this.addRenderableWidget(Button.builder(Component.literal("合并"), b -> doMerge())
                .pos(cx + 76, y).size(84, 20).build());
        y += 30;

        // 状态（训练中禁用按钮，完成后异步刷新）
        this.statusBtn = this.addRenderableWidget(Button.builder(
                        Component.literal(status.isEmpty() ? "操作结果将显示于此" : status), b -> {})
                .pos(cx - 160, y).size(320, 20).build());
        y += 34;

        this.addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
                .pos(cx - 60, y).size(120, 20).build());
    }

    private void setStatus(String s) {
        this.status = s;
        if (this.statusBtn != null) this.statusBtn.setMessage(Component.literal(s));
    }

    private void refresh() {
        Minecraft.getInstance().setScreen(new MlTrainingScreen(parent));
    }

    private void doTrain() {
        if (MlRegistry.isTraining()) return;
        String name = nameBox.getValue().trim();
        if (name.isEmpty()) name = "trained";
        setStatus("训练中（后台执行，可继续操作）...");
        MlRegistry.trainAsync(name, msg -> {
            setStatus(msg);
            refresh();
        });
    }

    private void doSelect() {
        try {
            String name = nameBox.getValue().trim();
            ModConfig.Ml.MODEL.setStringValue(name);
            ModConfig.INSTANCE.save();
            MlRegistry.reload();
            setStatus("已选择模型：" + name);
        } catch (Exception e) {
            setStatus("选择失败：" + e.getClass().getSimpleName());
        }
    }

    private void doMerge() {
        try {
            String a = mergeA.getValue().trim(), b = mergeB.getValue().trim();
            String out = nameBox.getValue().trim();
            if (out.isEmpty()) out = "merged";
            double w = ModConfig.Ml.MERGE_WEIGHT.getDoubleValue();
            boolean ok = MlRegistry.merge(a, b, out, w);
            setStatus(ok ? ("已合并 " + a + " + " + b + " → " + out) : "合并失败：模型不存在");
        } catch (Exception e) {
            setStatus("合并异常：" + e.getClass().getSimpleName());
        }
    }

    @Override
    public void render(net.minecraft.client.gui.GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g, mouseX, mouseY, partialTick);
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(this.font, this.title, this.width / 2, 16, 0xFFFFFF);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }
}
