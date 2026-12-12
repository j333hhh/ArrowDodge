package com.arrowdodge.ml;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** 数据集：JSONL 样本的采样落盘与读取，供训练器批量载入多份记录。 */
public final class MlData {
    private MlData() {}

    /** 数据集目录：config/arrow-dodge/datasets/ */
    public static Path datasetDir(Path configDir) {
        return configDir.resolve("arrow-dodge").resolve("datasets");
    }

    /** 模型目录：config/arrow-dodge/models/ */
    public static Path modelDir(Path configDir) {
        return configDir.resolve("arrow-dodge").resolve("models");
    }

    /** 把单个样本序列化为 JSON 对象 */
    private static JsonObject toJson(MlFeature f) {
        JsonObject o = new JsonObject();
        o.addProperty("_type", "ml-sample");
        o.addProperty("tick", f.tick);
        o.addProperty("kind", f.kind);
        o.addProperty("source", f.source);
        o.addProperty("highSpeed", f.highSpeed);
        o.addProperty("dodgeAction", f.dodgeAction);
        JsonArray in = new JsonArray();
        for (float v : f.in) in.add(v);
        o.add("in", in);
        JsonArray out = new JsonArray();
        for (float v : f.out) out.add(v);
        o.add("out", out);
        return o;
    }

    /** 追加一条样本到指定数据集文件（兼容旧调用） */
    public static void append(Path file, MlFeature f) {
        appendBatch(file, List.of(f));
    }

    /**
     * 批量追加样本：一次打开文件写入多条目。
     * 供异步采样 worker 使用，避免每 tick 每条投掷物都开关文件。
     */
    public static void appendBatch(Path file, List<MlFeature> batch) {
        if (batch == null || batch.isEmpty()) return;
        try {
            Files.createDirectories(file.getParent());
            try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                for (MlFeature f : batch) {
                    w.write(toJson(f).toString());
                    w.newLine();
                }
            }
        } catch (IOException ignored) {}
    }

    /** 从单个文件读取样本 */
    public static List<MlFeature> read(Path file) {
        List<MlFeature> list = new ArrayList<>();
        if (!Files.exists(file)) return list;
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            lines.forEach(line -> {
                try {
                    JsonObject o = JsonParser.parseString(line).getAsJsonObject();
                    JsonArray inA = o.getAsJsonArray("in");
                    JsonArray outA = o.getAsJsonArray("out");
                    if (inA.size() < MlFeature.INPUTS || outA.size() < MlFeature.OUTPUTS) return;
                    MlFeature f = new MlFeature();
                    for (int i = 0; i < MlFeature.INPUTS; i++) f.in[i] = inA.get(i).getAsFloat();
                    for (int i = 0; i < MlFeature.OUTPUTS; i++) f.out[i] = outA.get(i).getAsFloat();
                    f.kind = o.has("kind") ? o.get("kind").getAsString() : "";
                    f.source = o.has("source") ? o.get("source").getAsString() : "";
                    f.dodgeAction = o.has("dodgeAction") ? o.get("dodgeAction").getAsString() : "none";
                    f.highSpeed = o.has("highSpeed") && o.get("highSpeed").getAsBoolean();
                    list.add(f);
                } catch (RuntimeException ignored) {}
            });
        } catch (IOException ignored) {}
        return list;
    }

    /** 读取目录下所有 .jsonl / .json 数据集文件，合并样本 */
    public static List<MlFeature> readAll(Path dir) {
        List<MlFeature> all = new ArrayList<>();
        if (!Files.isDirectory(dir)) return all;
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> {
                String n = p.getFileName().toString().toLowerCase();
                return n.endsWith(".jsonl") || n.endsWith(".json");
            }).sorted().forEach(p -> all.addAll(read(p)));
        } catch (IOException ignored) {}
        return all;
    }

    /**
     * 快速统计数据集样本数：只数非空行，不解析 JSON。
     * 供训练界面显示，避免为显示一个数字就把全部样本解析进内存。
     */
    public static int countLines(Path dir) {
        int total = 0;
        if (!Files.isDirectory(dir)) return 0;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.filter(path -> {
                String n = path.getFileName().toString().toLowerCase();
                return n.endsWith(".jsonl") || n.endsWith(".json");
            }).collect(java.util.stream.Collectors.toList())) {
                try (Stream<String> lines = Files.lines(p, StandardCharsets.UTF_8)) {
                    total += (int) lines.filter(line -> !line.isBlank()).count();
                } catch (IOException ignored) {}
            }
        } catch (IOException ignored) {}
        return total;
    }

    /** 列出目录下所有模型文件名（不含扩展名） */
    public static List<String> listModels(Path dir) {
        List<String> names = new ArrayList<>();
        if (!Files.isDirectory(dir)) return names;
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .forEach(p -> {
                        String n = p.getFileName().toString();
                        names.add(n.substring(0, n.length() - 5));
                    });
        } catch (IOException ignored) {}
        names.sort(String::compareTo);
        return names;
    }
}
