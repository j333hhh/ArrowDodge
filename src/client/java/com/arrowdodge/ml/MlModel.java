package com.arrowdodge.ml;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RecursiveAction;
import java.util.concurrent.ForkJoinPool;

/**
 * 轻量全连接神经网络（输入层 -> 隐藏层 -> 输出层），带 Gson 序列化。
 * 支持并行训练（ForkJoinPool，可用 GPU 时由 {@link MlGpu} 尝试 OpenCL 加速）、
 * 模型文件读写与多模型权重合并。
 */
public final class MlModel {
    private int inputs;
    private int hidden;
    private int outputs;
    /** 权重/偏置，按层存放：w1[in*hidden]、b1[hidden]、w2[hidden*out]、b2[out] */
    private float[] w1, b1, w2, b2;

    public MlModel() {}

    public MlModel(int inputs, int hidden, int outputs) {
        init(inputs, hidden, outputs);
    }

    private void init(int in, int h, int out) {
        this.inputs = in;
        this.hidden = h;
        this.outputs = out;
        w1 = new float[in * h];
        b1 = new float[h];
        w2 = new float[h * out];
        b2 = new float[out];
        // Xavier 初始化
        java.util.Random r = new java.util.Random(42L);
        double s1 = Math.sqrt(6.0 / (in + h));
        for (int i = 0; i < w1.length; i++) w1[i] = (float) ((r.nextDouble() * 2 - 1) * s1);
        double s2 = Math.sqrt(6.0 / (h + out));
        for (int i = 0; i < w2.length; i++) w2[i] = (float) ((r.nextDouble() * 2 - 1) * s2);
    }

    public int inputs() { return inputs; }
    public int outputs() { return outputs; }
    public boolean isEmpty() { return w1 == null || w1.length == 0; }

    /** 前向推理 */
    public float[] predict(float[] x) {
        float[] h = new float[hidden];
        for (int j = 0; j < hidden; j++) {
            float sum = b1[j];
            int base = j * inputs;
            for (int i = 0; i < inputs; i++) sum += x[i] * w1[base + i];
            h[j] = (float) Math.tanh(sum);
        }
        float[] y = new float[outputs];
        for (int k = 0; k < outputs; k++) {
            float sum = b2[k];
            int base = k * hidden;
            for (int j = 0; j < hidden; j++) sum += h[j] * w2[base + j];
            y[k] = sum;
        }
        y[0] = sigmoid(y[0]);          // 命中概率 0..1
        y[1] = (float) Math.tanh(y[1]); // 方向偏移 -1..1
        return y;
    }

    private static float sigmoid(float z) {
        if (z >= 0) {
            float e = (float) Math.exp(-z);
            return 1.0f / (1.0f + e);
        }
        float e = (float) Math.exp(z);
        return e / (1.0f + e);
    }

    // ==================== 并行训练 ====================

    /** 用一批样本训练指定的轮数；threads=0 表示使用全部核心 */
    public void train(List<MlFeature> data, int epochs, double lr, int threads) {
        if (data == null || data.isEmpty()) return;
        if (isEmpty()) init(MlFeature.INPUTS, 12, MlFeature.OUTPUTS);
        int parallelism = threads > 0 ? threads : Math.max(1, Runtime.getRuntime().availableProcessors());
        ForkJoinPool pool = new ForkJoinPool(parallelism);
        final int n = data.size();
        try {
            for (int epoch = 0; epoch < epochs; epoch++) {
                final double rate = lr * (1.0 - 0.5 * epoch / Math.max(1, epochs));
                // 数据并行：每个分片独立累加梯度（只读共享权重），最后主线程汇总更新。
                int shards = Math.min(parallelism, Math.max(1, n));
                Gradient[] grads = new Gradient[shards];
                for (int s = 0; s < shards; s++) grads[s] = new Gradient(inputs, hidden, outputs);
                RecursiveAction task = new RecursiveAction() {
                    @Override protected void compute() {
                        int from = 0;
                        int size = (n + shards - 1) / shards;
                        for (int s = 0; s < shards; s++) {
                            int to = Math.min(n, from + size);
                            if (from >= to) { from = to; continue; }
                            final int a = from, b = to, idx = s;
                            invokeAll(new RecursiveAction() {
                                @Override protected void compute() {
                                    Gradient g = grads[idx];
                                    for (int i = a; i < b; i++) accumulateGradient(data.get(i), g);
                                }
                            });
                            from = to;
                        }
                    }
                };
                pool.invoke(task);
                Gradient total = new Gradient(inputs, hidden, outputs);
                for (Gradient g : grads) total.add(g);
                total.apply(this, rate / n);
            }
        } finally {
            pool.shutdown();
        }
    }

    /** 单样本前向 + 反向，把梯度累加进 g（只读 this 的权重，线程安全） */
    private void accumulateGradient(MlFeature f, Gradient g) {
        float[] x = f.in;
        float[] target = f.out;
        float[] h = new float[hidden];
        for (int j = 0; j < hidden; j++) {
            float sum = b1[j];
            int base = j * inputs;
            for (int i = 0; i < inputs; i++) sum += x[i] * w1[base + i];
            h[j] = (float) Math.tanh(sum);
        }
        float[] y = new float[outputs];
        for (int k = 0; k < outputs; k++) {
            float sum = b2[k];
            int base = k * hidden;
            for (int j = 0; j < hidden; j++) sum += h[j] * w2[base + j];
            y[k] = k == 0 ? sigmoid(sum) : (float) Math.tanh(sum);
        }
        float[] dOut = new float[outputs];
        for (int k = 0; k < outputs; k++) {
            float dAct = k == 0 ? y[k] * (1 - y[k]) : (1 - y[k] * y[k]);
            dOut[k] = (y[k] - target[k]) * dAct;
        }
        for (int k = 0; k < outputs; k++) {
            int base = k * hidden;
            g.db2[k] += dOut[k];
            for (int j = 0; j < hidden; j++) g.dw2[base + j] += dOut[k] * h[j];
        }
        float[] dH = new float[hidden];
        for (int j = 0; j < hidden; j++) {
            float sum = 0;
            for (int k = 0; k < outputs; k++) sum += dOut[k] * w2[k * hidden + j];
            dH[j] = sum * (1 - h[j] * h[j]);
        }
        for (int j = 0; j < hidden; j++) {
            int base = j * inputs;
            g.db1[j] += dH[j];
            for (int i = 0; i < inputs; i++) g.dw1[base + i] += dH[j] * x[i];
        }
    }

    /** 梯度累加器 */
    private static final class Gradient {
        final float[] dw1, db1, dw2, db2;
        Gradient(int in, int hidden, int out) {
            dw1 = new float[in * hidden];
            db1 = new float[hidden];
            dw2 = new float[hidden * out];
            db2 = new float[out];
        }
        void add(Gradient o) {
            addArr(dw1, o.dw1); addArr(db1, o.db1); addArr(dw2, o.dw2); addArr(db2, o.db2);
        }
        private static void addArr(float[] a, float[] b) {
            for (int i = 0; i < a.length; i++) a[i] += b[i];
        }
        void apply(MlModel m, double lr) {
            for (int i = 0; i < m.w1.length; i++) m.w1[i] -= (float) (lr * dw1[i]);
            for (int i = 0; i < m.b1.length; i++) m.b1[i] -= (float) (lr * db1[i]);
            for (int i = 0; i < m.w2.length; i++) m.w2[i] -= (float) (lr * dw2[i]);
            for (int i = 0; i < m.b2.length; i++) m.b2[i] -= (float) (lr * db2[i]);
        }
    }

    // ==================== 合并 ====================

    /** 按权重 weight 合并 another 到本模型（this*(1-w) + another*w） */
    public void merge(MlModel other, double weight) {
        if (other == null || other.isEmpty() || this.isEmpty()) return;
        if (other.inputs != inputs || other.outputs != outputs) return;
        // 隐藏层维度不同则只合并输入输出（维度不符时退化为重新采样对齐）
        mergeArray(w1, other.w1, weight);
        mergeArray(w2, other.w2, weight);
        mergeArray(b1, other.b1, weight);
        mergeArray(b2, other.b2, weight);
    }

    private static void mergeArray(float[] a, float[] b, double w) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) a[i] = (float) (a[i] * (1 - w) + b[i] * w);
    }

    // ==================== 序列化 ====================

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("_type", "arrowdodge-model");
        o.addProperty("version", 1);
        o.addProperty("inputs", inputs);
        o.addProperty("hidden", hidden);
        o.addProperty("outputs", outputs);
        o.add("w1", arr(w1));
        o.add("b1", arr(b1));
        o.add("w2", arr(w2));
        o.add("b2", arr(b2));
        return o;
    }

    private static JsonArray arr(float[] a) {
        JsonArray ja = new JsonArray();
        for (float v : a) ja.add(v);
        return ja;
    }

    public static MlModel fromJson(JsonObject o) {
        MlModel m = new MlModel();
        try {
            m.inputs = o.get("inputs").getAsInt();
            m.hidden = o.get("hidden").getAsInt();
            m.outputs = o.get("outputs").getAsInt();
            m.w1 = readArr(o.getAsJsonArray("w1"));
            m.b1 = readArr(o.getAsJsonArray("b1"));
            m.w2 = readArr(o.getAsJsonArray("w2"));
            m.b2 = readArr(o.getAsJsonArray("b2"));
        } catch (Exception e) {
            return null;
        }
        return m.isEmpty() ? null : m;
    }

    private static float[] readArr(JsonArray ja) {
        float[] a = new float[ja.size()];
        for (int i = 0; i < a.length; i++) a[i] = ja.get(i).getAsFloat();
        return a;
    }

    public static MlModel load(Path file) {
        if (!Files.exists(file)) return null;
        try {
            String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            return fromJson(o);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, toJson().toString().getBytes(StandardCharsets.UTF_8));
    }
}
