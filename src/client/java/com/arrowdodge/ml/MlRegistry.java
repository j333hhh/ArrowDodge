package com.arrowdodge.ml;

import com.arrowdodge.ProjectileAnalysis;
import com.arrowdodge.config.ModConfig;
import fi.dy.masa.malilib.util.FileUtils;
import net.minecraft.client.player.LocalPlayer;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 模型注册与推理门面。
 *
 * <p>训练与采样全部异步：训练放到后台守护线程，绝不阻塞渲染线程（避免点击训练按钮
 * 造成的卡顿/崩溃）；采样写入走队列 + 单 worker 批量落盘，避免每 tick 每条投掷物
 * 开关文件。所有 IO 都包异常保护，任何失败都不会冒泡到游戏主线程。
 */
public final class MlRegistry {
    private static MlModel modelCache = null;
    private static String loadedName = "";

    /** 采样队列与后台 worker */
    private static final ConcurrentLinkedQueue<MlFeature> sampleQueue = new ConcurrentLinkedQueue<>();
    private static final AtomicBoolean workerRunning = new AtomicBoolean(false);
    private static final AtomicBoolean training = new AtomicBoolean(false);

    /** 训练/采样样本上限，防止超大文件耗尽内存 */
    private static final int MAX_TRAIN_SAMPLES = 20000;
    private static final int MAX_QUEUE = 20000;

    private MlRegistry() {}

    private static Path modelDir() {
        return MlData.modelDir(FileUtils.getConfigDirectory());
    }

    /** 重新加载当前选中的模型（配置变更或训练完成后调用） */
    public static void reload() {
        try {
            String name = ModConfig.Ml.MODEL.getStringValue();
            modelCache = MlModel.load(modelDir().resolve(safeName(name) + ".json"));
            loadedName = name;
        } catch (Exception ignored) {
            modelCache = null;
        }
    }

    private static MlModel model() {
        String name = ModConfig.Ml.MODEL.getStringValue();
        if (modelCache == null || !name.equals(loadedName)) reload();
        return modelCache;
    }

    private static String safeName(String s) {
        if (s == null || s.isBlank()) return "default";
        return s.replaceAll("[^A-Za-z0-9_\\-]", "_");
    }

    /**
     * 附加判定结果。
     * @return [命中概率(0..1), 躲避方向偏移(-1..1)]；无模型或异常时返回 null
     */
    public static float[] infer(ProjectileAnalysis a, LocalPlayer player) {
        if (!ModConfig.Detection.EXTRA_MODEL_DETECT.getBooleanValue()) return null;
        try {
            MlModel m = model();
            if (m == null || m.isEmpty() || m.inputs() != MlFeature.INPUTS) return null;
            MlFeature f = MlFeature.from(a, player, 0L);
            return m.predict(f.in);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 采样一次投掷物特征（仅入队，不落盘） */
    public static void sample(ProjectileAnalysis a, LocalPlayer player, long tick) {
        if (!ModConfig.Detection.ML_SAMPLING.getBooleanValue()) return;
        if (a.fromSelf) return;
        if (sampleQueue.size() >= MAX_QUEUE) return;
        try {
            sampleQueue.add(MlFeature.from(a, player, tick));
            startWorker();
        } catch (Exception ignored) {}
    }

    /** 启动采样 worker（单实例，批量写盘后退出） */
    private static void startWorker() {
        if (!workerRunning.compareAndSet(false, true)) return;
        Thread worker = new Thread(() -> {
            try {
                Path dir = MlData.datasetDir(FileUtils.getConfigDirectory());
                String file = "train-" + LocalDate.now().toString() + ".jsonl";
                List<MlFeature> batch = new ArrayList<>(256);
                MlFeature f;
                while ((f = sampleQueue.poll()) != null) {
                    batch.add(f);
                    if (batch.size() >= 256) {
                        MlData.appendBatch(dir.resolve(file), batch);
                        batch.clear();
                    }
                }
                if (!batch.isEmpty()) MlData.appendBatch(dir.resolve(file), batch);
            } catch (Exception ignored) {
            } finally {
                workerRunning.set(false);
                // 期间可能又有新样本入队，补启动一次
                if (!sampleQueue.isEmpty()) startWorker();
            }
        }, "arrowdodge-ml-sample");
        worker.setDaemon(true);
        worker.start();
    }

    /** 训练集样本数（磁盘扫描，供训练界面显示；异常返回 0） */
    public static int sampleCount() {
        try {
            return MlData.countLines(MlData.datasetDir(FileUtils.getConfigDirectory()));
        } catch (Exception ignored) {
            return 0;
        }
    }

    /**
     * 异步训练：后台线程执行，完成后回调 status（回调已切回客户端线程）。
     * 若已有训练在进行则忽略。返回是否成功启动。
     */
    public static boolean trainAsync(String modelName, Consumer<String> statusCallback) {
        if (!training.compareAndSet(false, true)) {
            statusCallback.accept("已有训练任务在进行中");
            return false;
        }
        Thread t = new Thread(() -> {
            String result;
            try {
                int n = train(modelName);
                result = n > 0 ? ("训练完成：" + n + " 条样本 → " + safeName(modelName)) : "训练失败：无样本或写入失败";
            } catch (Throwable e) {
                result = "训练异常：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            } finally {
                training.set(false);
            }
            final String msg = result;
            try {
                net.minecraft.client.Minecraft.getInstance().execute(() -> statusCallback.accept(msg));
            } catch (Exception ignored) {
                statusCallback.accept(msg);
            }
        }, "arrowdodge-ml-train");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** 用数据集训练并保存为指定名称的模型；返回样本数（供异步任务内部调用） */
    private static int train(String modelName) {
        Path dir = MlData.datasetDir(FileUtils.getConfigDirectory());
        List<MlFeature> data = MlData.readAll(dir);
        if (data.isEmpty()) return 0;
        // 样本上限：超大文件只取前 MAX_TRAIN_SAMPLES 条，防止内存/耗时失控
        if (data.size() > MAX_TRAIN_SAMPLES) data = new ArrayList<>(data.subList(0, MAX_TRAIN_SAMPLES));
        // 训练线程数限制到合理范围：0=自动（封顶 8），避免 ForkJoinPool 开过多线程
        int threads = MlGpu.resolveThreads(ModConfig.Ml.THREADS.getIntegerValue());
        threads = Math.max(1, Math.min(8, threads));
        int hidden = ModConfig.Ml.HIDDEN_UNITS.getIntegerValue();
        int epochs = ModConfig.Ml.EPOCHS.getIntegerValue();
        double lr = ModConfig.Ml.LEARNING_RATE.getDoubleValue();
        MlModel m = new MlModel(MlFeature.INPUTS, hidden, MlFeature.OUTPUTS);
        m.train(data, epochs, lr, threads);
        Path out = modelDir().resolve(safeName(modelName) + ".json");
        try {
            m.save(out);
        } catch (java.io.IOException e) {
            return 0;
        }
        if (safeName(modelName).equals(ModConfig.Ml.MODEL.getStringValue())) reload();
        return data.size();
    }

    /** 合并两个模型为新模型；返回是否成功 */
    public static boolean merge(String a, String b, String outName, double weight) {
        try {
            MlModel ma = MlModel.load(modelDir().resolve(safeName(a) + ".json"));
            MlModel mb = MlModel.load(modelDir().resolve(safeName(b) + ".json"));
            if (ma == null || mb == null) return false;
            ma.merge(mb, weight);
            ma.save(modelDir().resolve(safeName(outName) + ".json"));
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static List<String> models() {
        try {
            return MlData.listModels(modelDir());
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    public static boolean isTraining() {
        return training.get();
    }
}
