package com.arrowdodge;

import com.arrowdodge.config.ModConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.util.FileUtils;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZMethod;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 飞行日志录制器（v2 — 异步架构）。
 *
 * <p>主线程只做轻量采样并把不可变事件放入 {@link #queue}；所有 JSON 序列化、
 * 文件 IO 与 LZMA2 7z 压缩由独立的 daemon worker 线程完成，避免录制时主线程掉帧。</p>
 *
 * <p>仅记录「触发过躲避」的投掷物（dodgeAction != none）。每个压缩包首行为
 * header，含全部配置快照与系统信息；每条记录附带 ≥5 项系统/网络遥测。</p>
 */
public final class FlightLogger {

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final int MAX_TRAJECTORY_POINTS = 128;
    private static final int FLUSH_INTERVAL = 40;

    /** 主线程 -> worker 的无锁队列 */
    private static final ConcurrentLinkedQueue<LogEvent> queue = new ConcurrentLinkedQueue<>();
    private static volatile Worker worker = null;
    private static volatile boolean sessionActive = false;
    private static volatile String lastDodgeAction = "none";

    private static long tickCounter = 0;

    // 视角角速度采样缓存（仅主线程访问）
    private static double lastYawDeg = Double.NaN;
    private static double lastPitchDeg = 0.0;
    private static long lastSampleTick = -1;

    private FlightLogger() {}

    private static boolean isRecording() {
        return ModConfig.Logging.RECORD_FLIGHTS.getBooleanValue();
    }

    private static void ensureWorker() {
        if (worker == null) {
            synchronized (FlightLogger.class) {
                if (worker == null) {
                    worker = new Worker();
                    worker.start();
                }
            }
        }
    }

    /** 供躲避逻辑写入当前采取的躲避动作（兼容旧调用，关联到最近的在飞投掷物） */
    public static void markDodgeAction(String action) {
        markDodgeAction(action, -1);
    }

    /** 精确关联到目标投掷物 entityId 的躲避动作 */
    public static void markDodgeAction(String action, int entityId) {
        lastDodgeAction = action;
        if (isRecording()) {
            ensureWorker();
            queue.offer(new ActionEvent(action, tickCounter, entityId));
        }
    }

    /** 每客户端 tick 调用：按采样间隔入队系统/网络遥测；检测录制开关的关闭 */
    public static void onTick(Minecraft mc) {
        tickCounter++;
        boolean want = isRecording();
        if (!want) {
            if (sessionActive) {
                sessionActive = false;
                queue.offer(new StopEvent());
            }
            return;
        }
        ensureWorker();
        sessionActive = true;
        // 性能：遥测无需每 tick 采样。默认每 4 tick 一次，队列压力降低 75%。
        int interval = Math.max(1, ModConfig.Logging.TELEMETRY_INTERVAL.getIntegerValue());
        if (tickCounter % interval == 0) {
            queue.offer(sampleTick(mc));
        }
    }

    /** 主线程轻量采样（不触碰文件/JSON） */
    private static TickEvent sampleTick(Minecraft mc) {
        TickEvent e = new TickEvent();
        e.tick = tickCounter;
        Runtime rt = Runtime.getRuntime();
        e.fps = mc.getFps();
        e.memUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0);
        e.memMaxMb = rt.maxMemory() / (1024.0 * 1024.0);
        e.threads = rt.availableProcessors();
        e.timestamp = System.currentTimeMillis();

        if (mc.level != null) {
            e.worldTime = mc.level.getDayTime();
            e.dimension = mc.level.dimension().identifier().toString();
        }
        if (mc.getConnection() != null && mc.getConnection().getOnlinePlayers() != null) {
            e.onlinePlayers = mc.getConnection().getOnlinePlayers().size();
        }
        if (mc.player != null) {
            Vec3 pos = mc.player.position();
            e.px = pos.x; e.py = pos.y; e.pz = pos.z;
            e.yawDeg = normalizeDeg(mc.player.getYRot());
            e.pitchDeg = mc.player.getXRot();
            Vec3 v = mc.player.getDeltaMovement();
            e.pvx = v.x; e.pvy = v.y; e.pvz = v.z;

            // 视角角速度（度/秒，20 TPS），同一 tick 只算一次
            if (lastSampleTick >= 0 && !Double.isNaN(lastYawDeg) && tickCounter > lastSampleTick) {
                long dt = tickCounter - lastSampleTick;
                e.yawRate = angleDelta(e.yawDeg - lastYawDeg) * 20.0 / dt;
                e.pitchRate = (e.pitchDeg - lastPitchDeg) * 20.0 / dt;
            }
            lastYawDeg = e.yawDeg;
            lastPitchDeg = e.pitchDeg;
            lastSampleTick = tickCounter;

            e.healthHalf = Math.round(mc.player.getHealth() * 2.0f);
            if (mc.getConnection() != null) {
                PlayerInfo pi = mc.getConnection().getPlayerInfo(mc.player.getUUID());
                if (pi != null) e.pingMs = pi.getLatency();
            }
        }
        return e;
    }

    /** 记录一条“预测命中”的投掷物（每 tick 由 ProjectileTracker 调用） */
    public static void recordHit(Projectile p, ProjectileAnalysis a, Entity owner) {
        if (!isRecording()) return;
        // 性能：按采样间隔节流，避免每 tick 每个投掷物都构造事件并入队
        int interval = Math.max(1, ModConfig.Logging.SAMPLE_INTERVAL.getIntegerValue());
        if (tickCounter % interval != 0) return;
        ensureWorker();
        // 记录综合决策后的最终躲避方向（而非单支箭的初始法线），使日志能真实反映躲避决策
        double loggedDodgeYaw = a.dodgeYaw;
        DodgePlanner.Plan plan = ThreatState.getPlan();
        if (plan != null && plan.combined) loggedDodgeYaw = plan.dodgeYaw;
        HitEvent e = HitEvent.from(tickCounter, p, a.kind, a.position, a.velocity, owner,
                a.incomingYaw, loggedDodgeYaw, a.estimatedDamage, a.ticksToHit, a.hitPoint,
                a.reflectable, a.trajectory, lastDodgeAction);
        e.predictedHit = true;
        queue.offer(e);
    }

    /** 记录一条“未命中”的投掷物（供对比分析） */
    public static void recordMiss(Projectile p, ProjectileKind kind, Vec3 pos, Vec3 vel,
                                  Entity owner, List<Vec3> path) {
        if (!isRecording()) return;
        int interval = Math.max(1, ModConfig.Logging.SAMPLE_INTERVAL.getIntegerValue());
        if (tickCounter % interval != 0) return;
        ensureWorker();
        double yaw = Math.atan2(-vel.z, -vel.x);
        HitEvent e = HitEvent.from(tickCounter, p, kind, pos, vel, owner, yaw, yaw,
                0.0f, Integer.MAX_VALUE, null, false, path, lastDodgeAction);
        e.predictedHit = false;
        queue.offer(e);
    }

    /** 切换世界/重连：入队收尾命令 */
    public static void reset() {
        sessionActive = false;
        lastDodgeAction = "none";
        lastSampleTick = -1;
        lastYawDeg = Double.NaN;
        queue.offer(new ResetEvent());
    }

    // ==================== 事件定义 ====================

    private interface LogEvent {}

    private static final class TickEvent implements LogEvent {
        long tick;
        int fps;
        int pingMs = -1;
        double memUsedMb, memMaxMb;
        int threads;
        long worldTime;
        String dimension = "";
        int onlinePlayers;
        long timestamp;
        int healthHalf = -1;
        // 玩家状态
        double px, py, pz;
        double yawDeg, pitchDeg;
        double yawRate, pitchRate;
        double pvx, pvy, pvz;

        TickEvent copy() {
            TickEvent c = new TickEvent();
            c.tick = tick; c.fps = fps; c.pingMs = pingMs;
            c.memUsedMb = memUsedMb; c.memMaxMb = memMaxMb; c.threads = threads;
            c.worldTime = worldTime; c.dimension = dimension; c.onlinePlayers = onlinePlayers;
            c.timestamp = timestamp; c.healthHalf = healthHalf;
            c.px = px; c.py = py; c.pz = pz;
            c.yawDeg = yawDeg; c.pitchDeg = pitchDeg;
            c.yawRate = yawRate; c.pitchRate = pitchRate;
            c.pvx = pvx; c.pvy = pvy; c.pvz = pvz;
            return c;
        }
    }

    private static final class HitEvent implements LogEvent {
        long tick;
        int entityId;
        ProjectileKind kind;
        String ownerName = "unknown";
        boolean fromSelf;
        boolean reflectable;
        boolean predictedHit;
        float predictedDamage;
        int ticksToHit = Integer.MAX_VALUE;
        Vec3 hitPoint;
        double incomingYawDeg, dodgeYawDeg;
        double vx, vy, vz;
        Vec3 pos;
        List<Vec3> path;
        String dodgeAction = "none";

        static HitEvent from(long tick, Projectile p, ProjectileKind kind, Vec3 pos, Vec3 vel,
                             Entity owner, double incomingYaw, double dodgeYaw, float damage,
                             int ticksToHit, Vec3 hitPoint, boolean reflectable, List<Vec3> path,
                             String action) {
            HitEvent e = new HitEvent();
            e.tick = tick;
            e.entityId = p.getId();
            e.kind = kind;
            e.ownerName = owner instanceof net.minecraft.world.entity.player.Player pl
                    ? pl.getName().getString() : (owner == null ? "unknown" : owner.getType().toString());
            e.fromSelf = owner == Minecraft.getInstance().player;
            e.reflectable = reflectable;
            e.predictedDamage = damage;
            e.ticksToHit = ticksToHit;
            e.hitPoint = hitPoint;
            e.incomingYawDeg = Math.toDegrees(incomingYaw);
            e.dodgeYawDeg = Math.toDegrees(dodgeYaw);
            e.vx = vel.x; e.vy = vel.y; e.vz = vel.z;
            e.pos = pos;
            e.path = path;
            e.dodgeAction = action == null ? "none" : action;
            return e;
        }
    }

    private static final class ActionEvent implements LogEvent {
        final String action;
        final long tick;
        final int entityId;
        ActionEvent(String action, long tick, int entityId) {
            this.action = action; this.tick = tick; this.entityId = entityId;
        }
    }

    private static final class StopEvent implements LogEvent {}
    private static final class ResetEvent implements LogEvent {}

    // ==================== Worker 线程 ====================

    private static final class Worker extends Thread {
        private volatile boolean running = true;
        private final Map<Integer, FlightRecord> active = new LinkedHashMap<>();
        private TickEvent lastTick = new TickEvent();
        private int lastHealthHalf = -1;
        private BufferedWriter writer = null;
        private Path tmpFile = null;
        private Path archiveFile = null;
        private long sinceFlush = 0;

        Worker() {
            setName("ArrowDodge-Logger");
            setDaemon(true);
        }

        @Override
        public void run() {
            while (running) {
                LogEvent ev = queue.poll();
                if (ev == null) {
                    try {
                        Thread.sleep(1);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    continue;
                }
                try {
                    handle(ev);
                } catch (Exception ex) {
                    System.err.println("[ArrowDodge] 日志 worker 处理事件异常: " + ex.getMessage());
                }
            }
            closeAndArchive();
        }

        private void handle(LogEvent ev) {
            if (ev instanceof TickEvent te) {
                handleTick(te);
            } else if (ev instanceof HitEvent he) {
                openWriter();
                FlightRecord r = active.computeIfAbsent(he.entityId, id -> new FlightRecord(id, he.tick));
                r.touch(he, lastTick);
            } else if (ev instanceof ActionEvent ae) {
                if (!"none".equals(ae.action)) {
                    if (ae.entityId >= 0) {
                        // 精确关联指定投掷物
                        FlightRecord r = active.get(ae.entityId);
                        if (r != null) r.dodgeAction = ae.action;
                    } else {
                        // 兼容旧调用：关联到最近 2 tick 内仍在飞的所有投掷物
                        for (FlightRecord r : active.values()) {
                            if (ae.tick - r.lastSeenTick <= 2) r.dodgeAction = ae.action;
                        }
                    }
                }
            } else if (ev instanceof StopEvent) {
                closeAndArchive();
            } else if (ev instanceof ResetEvent) {
                closeAndArchive();
                active.clear();
                lastHealthHalf = -1;
            }
        }

        private void handleTick(TickEvent te) {
            lastTick = te.copy();
            if (te.healthHalf >= 0 && lastHealthHalf >= 0 && te.healthHalf < lastHealthHalf) {
                int lost = lastHealthHalf - te.healthHalf;
                FlightRecord best = null;
                int bestTicks = Integer.MAX_VALUE;
                for (FlightRecord r : active.values()) {
                    if (!r.predictedHit) continue;
                    int t = r.ticksToHit == Integer.MAX_VALUE ? 9999 : r.ticksToHit;
                    if (t <= 6 && t < bestTicks) { best = r; bestTicks = t; }
                }
                if (best != null) {
                    best.actualHit = true;
                    best.actualDamage += lost;
                }
            }
            if (te.healthHalf >= 0) lastHealthHalf = te.healthHalf;

            long stale = ModConfig.Logging.STALE_TICKS.getIntegerValue();
            Iterator<Map.Entry<Integer, FlightRecord>> it = active.entrySet().iterator();
            while (it.hasNext()) {
                FlightRecord r = it.next().getValue();
                if (te.tick - r.lastSeenTick > stale) {
                    finishRecord(r);
                    it.remove();
                }
            }

            if (++sinceFlush >= FLUSH_INTERVAL) {
                flushWriter();
                sinceFlush = 0;
            }
        }

        /** 只写「触发过躲避」的记录 */
        private void finishRecord(FlightRecord r) {
            if ("none".equals(r.dodgeAction)) return;
            writeRecord(r);
        }

        private void openWriter() {
            if (writer != null) return;
            try {
                Path dir = FileUtils.getConfigDirectory().resolve("arrow-dodge").resolve("flights");
                Files.createDirectories(dir);
                String baseName = "flight-" + LocalDateTime.now().format(FILE_TIME);
                tmpFile = dir.resolve("." + baseName + ".jsonl.tmp");
                archiveFile = dir.resolve(baseName + ".7z");
                writer = Files.newBufferedWriter(tmpFile, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                writer.write(buildHeader());
                writer.newLine();
                System.out.println("[ArrowDodge] 飞行日志开始录制(异步): " + archiveFile.toAbsolutePath());
            } catch (IOException e) {
                System.err.println("[ArrowDodge] 无法创建飞行日志: " + e.getMessage());
                writer = null;
            }
        }

        private void flushWriter() {
            if (writer == null) return;
            try { writer.flush(); } catch (IOException ignored) {}
        }

        private void closeAndArchive() {
            for (FlightRecord r : active.values()) finishRecord(r);
            active.clear();
            flushWriter();
            if (writer != null) {
                try { writer.close(); } catch (IOException ignored) {}
                writer = null;
            }
            if (tmpFile != null && Files.exists(tmpFile) && archiveFile != null) {
                try {
                    compress7z(tmpFile, archiveFile);
                    Files.deleteIfExists(tmpFile);
                    System.out.println("[ArrowDodge] 飞行日志已压缩落盘: " + archiveFile.toAbsolutePath());
                } catch (IOException e) {
                    System.err.println("[ArrowDodge] 7z 压缩失败: " + e.getMessage());
                }
            }
            tmpFile = null;
            archiveFile = null;
        }

        private void compress7z(Path src, Path dst) throws IOException {
            String entryName = src.getFileName().toString();
            if (entryName.endsWith(".tmp")) entryName = entryName.substring(0, entryName.length() - 4);
            entryName = entryName.substring(1); // 去掉开头的 '.'

            // 关键：先写临时归档，验证 7z 签名后再原子替换目标文件。
            // 之前直接写目标文件，若压缩中途被打断会留下 32 字节零头的损坏文件。
            Path staging = dst.resolveSibling("." + dst.getFileName() + ".staging");
            boolean ok = false;
            try {
                // 首选 LZMA2；若运行时缺少 xz 库则降级为 COPY（无压缩 7z，仍可被 7z 解压）
                try {
                    write7z(src, staging, entryName, SevenZMethod.LZMA2);
                } catch (Throwable lzmaErr) {
                    System.err.println("[ArrowDodge] LZMA2 不可用，降级为 COPY 7z: " + lzmaErr);
                    Files.deleteIfExists(staging);
                    write7z(src, staging, entryName, SevenZMethod.COPY);
                }
                // 验证归档头：7z 必须以 37 7A BC AF 27 1C 开头
                if (!hasValid7zSignature(staging)) {
                    throw new IOException("7z 签名校验失败（压缩输出损坏）");
                }
                // 原子替换（跨平台：先删除目标再移动）
                Files.deleteIfExists(dst);
                Files.move(staging, dst);
                ok = true;
            } finally {
                if (!ok) {
                    Files.deleteIfExists(staging);
                    // 最终降级：若 7z 完全不可用，保留明文 JSONL，确保日志可分析
                    Path plain = dst.resolveSibling(dst.getFileName() + ".jsonl");
                    try {
                        Files.copy(src, plain, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        System.out.println("[ArrowDodge] 7z 不可用，已保留明文日志: " + plain.toAbsolutePath());
                    } catch (IOException ignored) {}
                }
            }
        }

        /** 校验文件是否为合法 7z（签名 37 7A BC AF 27 1C） */
        private static boolean hasValid7zSignature(Path p) throws IOException {
            byte[] sig = new byte[6];
            try (java.io.InputStream in = Files.newInputStream(p)) {
                int n = in.read(sig);
                if (n < 6) return false;
            }
            byte[] expect = {0x37, 0x7A, (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C};
            for (int i = 0; i < 6; i++) if (sig[i] != expect[i]) return false;
            return true;
        }

        private void write7z(Path src, Path dst, String entryName, SevenZMethod method) throws IOException {
            try (SevenZOutputFile out = new SevenZOutputFile(dst.toFile())) {
                out.setContentCompression(method);
                SevenZArchiveEntry entry = out.createArchiveEntry(src.toFile(), entryName);
                out.putArchiveEntry(entry);
                try (java.io.InputStream in = Files.newInputStream(src)) {
                    out.write(in);
                }
                out.closeArchiveEntry();
            }
        }

        // ---------------- 序列化 ----------------

        private String buildHeader() {
            JsonObject o = new JsonObject();
            o.addProperty("_type", "header");
            o.addProperty("schema", 2);
            o.addProperty("modVersion", modVersion());
            o.addProperty("timestamp", System.currentTimeMillis());

            JsonObject sys = new JsonObject();
            sys.addProperty("osName", System.getProperty("os.name", "?"));
            sys.addProperty("osVersion", System.getProperty("os.version", "?"));
            sys.addProperty("osArch", System.getProperty("os.arch", "?"));
            sys.addProperty("javaVersion", System.getProperty("java.version", "?"));
            sys.addProperty("javaVendor", System.getProperty("java.vendor", "?"));
            sys.addProperty("availableProcessors", Runtime.getRuntime().availableProcessors());
            sys.addProperty("maxMemoryMb", round(Runtime.getRuntime().maxMemory() / (1024.0 * 1024.0)));
            sys.addProperty("gameVersion", gameVersion());
            o.add("system", sys);

            JsonObject cfg = new JsonObject();
            for (ModConfig.Category cat : ModConfig.CATEGORIES) {
                JsonObject section = new JsonObject();
                for (IConfigBase opt : cat.options()) {
                    try {
                        section.add(opt.getName(), opt.getAsJsonElement());
                    } catch (Exception ignored) {
                        section.addProperty(opt.getName(), "<?>");
                    }
                }
                cfg.add(cat.name(), section);
            }
            o.add("config", cfg);
            return o.toString();
        }

        private String modVersion() {
            try {
                return FabricLoader.getInstance().getModContainer("arrow-dodge")
                        .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
            } catch (Exception e) { return "?"; }
        }

        private String gameVersion() {
            try {
                return FabricLoader.getInstance().getModContainer("minecraft")
                        .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
            } catch (Exception e) { return "?"; }
        }

        private void writeRecord(FlightRecord r) {
            if (writer == null) return;
            try {
                JsonObject o = new JsonObject();
                o.addProperty("_type", "flight");
                o.addProperty("tick", r.startTick);
                o.addProperty("id", r.entityId);
                o.addProperty("kind", r.kind.name());
                o.addProperty("source", r.kind.display());
                o.addProperty("owner", r.ownerName);
                o.addProperty("fromSelf", r.fromSelf);
                o.addProperty("reflectable", r.reflectable);
                o.addProperty("predictedHit", r.predictedHit);
                o.addProperty("predictedDamage", round(r.predictedDamage));
                o.addProperty("actualHit", r.actualHit);
                o.addProperty("actualDamage", r.actualDamage);
                o.addProperty("dodgeAction", r.dodgeAction);

                JsonObject dir = new JsonObject();
                dir.addProperty("incomingYawDeg", round(r.incomingYawDeg));
                dir.addProperty("dodgeYawDeg", round(r.dodgeYawDeg));
                dir.addProperty("vx", round(r.vx));
                dir.addProperty("vy", round(r.vy));
                dir.addProperty("vz", round(r.vz));
                dir.addProperty("speed", round(Math.sqrt(r.vx * r.vx + r.vy * r.vy + r.vz * r.vz)));
                o.add("direction", dir);

                JsonObject start = new JsonObject();
                start.addProperty("x", round(r.startX));
                start.addProperty("y", round(r.startY));
                start.addProperty("z", round(r.startZ));
                o.add("startPos", start);

                if (r.predictedHit && r.hitPoint != null) {
                    JsonObject hp = new JsonObject();
                    hp.addProperty("x", round(r.hitPoint.x));
                    hp.addProperty("y", round(r.hitPoint.y));
                    hp.addProperty("z", round(r.hitPoint.z));
                    hp.addProperty("ticksToHit", r.ticksToHit == Integer.MAX_VALUE ? -1 : r.ticksToHit);
                    o.add("hitPoint", hp);
                }

                if (r.startTelemetry != null) o.add("playerStart", playerFromTelemetry(r.startTelemetry));
                if (r.lastTelemetry != null) o.add("playerEnd", playerFromTelemetry(r.lastTelemetry));
                if (r.relStart != null) o.add("relativeStart", relativeToJson(r.relStart));
                if (r.relLast != null) o.add("relativeEnd", relativeToJson(r.relLast));
                if (r.lastTelemetry != null) o.add("telemetry", telemetryToJson(r.lastTelemetry));

                if (ModConfig.Logging.LOG_TRAJECTORY.getBooleanValue() && !r.trajectory.isEmpty()) {
                    JsonArray arr = new JsonArray();
                    for (Vec3 p : r.trajectory) {
                        JsonArray pt = new JsonArray();
                        pt.add(round(p.x)); pt.add(round(p.y)); pt.add(round(p.z));
                        arr.add(pt);
                    }
                    o.add("trajectory", arr);
                }

                if (ModConfig.Logging.LOG_TRAJECTORY.getBooleanValue() && !r.detail.isEmpty()) {
                    JsonArray detail = new JsonArray();
                    for (TrajectoryPoint tp : r.detail) {
                        JsonArray row = new JsonArray();
                        row.add(tp.tick);
                        row.add(round(tp.arrowX)); row.add(round(tp.arrowY)); row.add(round(tp.arrowZ));
                        row.add(round(tp.relX)); row.add(round(tp.relY)); row.add(round(tp.relZ));
                        row.add(round(tp.playerX)); row.add(round(tp.playerY)); row.add(round(tp.playerZ));
                        row.add(round(tp.playerYaw)); row.add(round(tp.playerPitch));
                        row.add(round(tp.playerSpeed)); row.add(tp.fps); row.add(tp.pingMs);
                        detail.add(row);
                    }
                    o.add("trajectoryDetail", detail);
                    JsonArray header = new JsonArray();
                    for (String h : TRAJECTORY_HEADER) header.add(h);
                    o.add("trajectoryDetailFields", header);
                }

                writer.write(o.toString());
                writer.newLine();
            } catch (IOException e) {
                System.err.println("[ArrowDodge] 写入飞行日志失败: " + e.getMessage());
            }
        }

        private static final String[] TRAJECTORY_HEADER = {
                "tick", "arrowX", "arrowY", "arrowZ",
                "relX", "relY", "relZ",
                "playerX", "playerY", "playerZ",
                "playerYawDeg", "playerPitchDeg", "playerSpeed",
                "fps", "pingMs"
        };
    }

    // ==================== 静态序列化辅助 ====================

    private static JsonObject playerFromTelemetry(TickEvent t) {
        JsonObject p = new JsonObject();
        p.addProperty("x", round(t.px));
        p.addProperty("y", round(t.py));
        p.addProperty("z", round(t.pz));
        p.addProperty("dimension", t.dimension);
        p.addProperty("worldTime", t.worldTime);
        p.addProperty("yawDeg", round(t.yawDeg));
        p.addProperty("pitchDeg", round(t.pitchDeg));
        p.addProperty("yawRateDegPerSec", round(t.yawRate));
        p.addProperty("pitchRateDegPerSec", round(t.pitchRate));
        p.addProperty("vx", round(t.pvx));
        p.addProperty("vy", round(t.pvy));
        p.addProperty("vz", round(t.pvz));
        p.addProperty("speed", round(Math.sqrt(t.pvx * t.pvx + t.pvy * t.pvy + t.pvz * t.pvz)));
        return p;
    }

    private static JsonObject telemetryToJson(TickEvent t) {
        JsonObject s = new JsonObject();
        s.addProperty("fps", t.fps);
        s.addProperty("pingMs", t.pingMs);
        s.addProperty("memUsedMb", round(t.memUsedMb));
        s.addProperty("memMaxMb", round(t.memMaxMb));
        s.addProperty("threads", t.threads);
        s.addProperty("dimension", t.dimension);
        s.addProperty("worldTime", t.worldTime);
        s.addProperty("onlinePlayers", t.onlinePlayers);
        s.addProperty("timestamp", t.timestamp);
        return s;
    }

    private static JsonObject relativeToJson(RelativeSnapshot rel) {
        JsonObject r = new JsonObject();
        r.addProperty("x", round(rel.x));
        r.addProperty("y", round(rel.y));
        r.addProperty("z", round(rel.z));
        r.addProperty("distance", round(rel.distance));
        r.addProperty("horizontalDistance", round(rel.horizontalDistance));
        return r;
    }

    private static double round(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return 0.0;
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static double normalizeDeg(double d) {
        d %= 360.0;
        if (d > 180.0) d -= 360.0;
        if (d <= -180.0) d += 360.0;
        return d;
    }

    private static double angleDelta(double d) { return normalizeDeg(d); }

    private static final class RelativeSnapshot {
        final double x, y, z;
        final double distance, horizontalDistance;
        RelativeSnapshot(Vec3 arrowPos, TickEvent t) {
            this.x = arrowPos.x - t.px;
            this.y = arrowPos.y - t.py;
            this.z = arrowPos.z - t.pz;
            this.horizontalDistance = Math.sqrt(this.x * this.x + this.z * this.z);
            this.distance = Math.sqrt(this.x * this.x + this.y * this.y + this.z * this.z);
        }
    }

    private static final class TrajectoryPoint {
        final long tick;
        final double arrowX, arrowY, arrowZ;
        final double relX, relY, relZ;
        final double playerX, playerY, playerZ;
        final double playerYaw, playerPitch, playerSpeed;
        final int fps, pingMs;
        TrajectoryPoint(long tick, Vec3 arrowPos, RelativeSnapshot rel, TickEvent t) {
            this.tick = tick;
            this.arrowX = arrowPos.x; this.arrowY = arrowPos.y; this.arrowZ = arrowPos.z;
            this.relX = rel.x; this.relY = rel.y; this.relZ = rel.z;
            this.playerX = t.px; this.playerY = t.py; this.playerZ = t.pz;
            this.playerYaw = t.yawDeg; this.playerPitch = t.pitchDeg;
            this.playerSpeed = Math.sqrt(t.pvx * t.pvx + t.pvy * t.pvy + t.pvz * t.pvz);
            this.fps = t.fps; this.pingMs = t.pingMs;
        }
    }

    /** 单个投掷物的进行中记录（worker 线程内使用） */
    private static final class FlightRecord {
        final int entityId;
        final long startTick;
        long lastSeenTick;
        ProjectileKind kind = ProjectileKind.OTHER;
        String ownerName = "unknown";
        boolean fromSelf;
        boolean reflectable;
        boolean predictedHit;
        boolean actualHit;
        float predictedDamage;
        int actualDamage;
        int ticksToHit = Integer.MAX_VALUE;
        Vec3 hitPoint;
        double incomingYawDeg, dodgeYawDeg;
        double vx, vy, vz;
        double startX, startY, startZ;
        String dodgeAction = "none";
        final List<Vec3> trajectory = new ArrayList<>();
        final List<TrajectoryPoint> detail = new ArrayList<>();
        TickEvent startTelemetry;
        TickEvent lastTelemetry;
        RelativeSnapshot relStart;
        RelativeSnapshot relLast;

        FlightRecord(int entityId, long startTick) {
            this.entityId = entityId;
            this.startTick = startTick;
            this.lastSeenTick = startTick;
        }

        void touch(HitEvent e, TickEvent t) {
            this.lastSeenTick = e.tick;
            this.kind = e.kind;
            this.ownerName = e.ownerName;
            this.fromSelf = e.fromSelf;
            this.reflectable = e.reflectable;
            this.predictedHit |= e.predictedHit;
            this.predictedDamage = Math.max(this.predictedDamage, e.predictedDamage);
            if (this.ticksToHit == Integer.MAX_VALUE || e.ticksToHit < this.ticksToHit) {
                this.ticksToHit = e.ticksToHit;
            }
            if (e.hitPoint != null) this.hitPoint = e.hitPoint;
            this.incomingYawDeg = e.incomingYawDeg;
            // 只用"预测命中"事件的躲避方向覆盖，避免 miss 事件（其 dodgeYaw=来向）污染决策记录
            if (e.predictedHit) this.dodgeYawDeg = e.dodgeYawDeg;
            this.vx = e.vx; this.vy = e.vy; this.vz = e.vz;
            // dodgeAction 只由 ActionEvent 精确写入，避免全局标记污染所有投掷物

            if (trajectory.isEmpty()) {
                this.startX = e.pos.x; this.startY = e.pos.y; this.startZ = e.pos.z;
            }
            RelativeSnapshot rel = new RelativeSnapshot(e.pos, t);
            if (trajectory.isEmpty()) {
                this.startTelemetry = t.copy();
                this.relStart = rel;
            }
            this.lastTelemetry = t.copy();
            this.relLast = rel;

            if (trajectory.isEmpty() || trajectory.size() < MAX_TRAJECTORY_POINTS) {
                trajectory.add(e.pos);
            }
            if (ModConfig.Logging.LOG_TRAJECTORY.getBooleanValue() && detail.size() < MAX_TRAJECTORY_POINTS) {
                detail.add(new TrajectoryPoint(e.tick, e.pos, rel, t));
            }
            if (e.path != null && !e.path.isEmpty() && trajectory.size() <= 2) {
                setTrajectory(e.path);
            }
        }

        void setTrajectory(List<Vec3> path) {
            trajectory.clear();
            int n = Math.min(path.size(), MAX_TRAJECTORY_POINTS);
            for (int i = 0; i < n; i++) trajectory.add(path.get(i));
            if (!trajectory.isEmpty()) {
                startX = trajectory.get(0).x;
                startY = trajectory.get(0).y;
                startZ = trajectory.get(0).z;
            }
        }
    }
}
