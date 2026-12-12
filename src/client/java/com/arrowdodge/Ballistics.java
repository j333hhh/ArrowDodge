package com.arrowdodge;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 纯数学弹道模拟，复刻 Minecraft 箭/弩箭在空气中的飞行物理。
 * 不依赖具体实体 API，便于单元测试与复用。
 */
public final class Ballistics {

    /** MC 中普通箭每 tick 的重力加速度（向下） */
    public static final double GRAVITY = 0.05;
    /** 空气中每 tick 的水平/垂直速度保留系数 */
    public static final double AIR_DRAG = 0.99;
    /** 模拟的最大 tick 数（约 5 秒 @20TPS） */
    public static final int MAX_SIM_TICKS = 100;

    private Ballistics() {}

    /**
     * 快速预判：投掷物在剩余寿命内是否可能接近目标点。
     * 纯标量运算、不分配对象，用于在昂贵弹道模拟前剔除明显无关的投掷物。
     * 依据：水平位移上限 = 初速/(1-drag)，垂直方向考虑重力下坠。
     */
    public static boolean couldThreaten(Vec3 startPos, Vec3 vel, Vec3 target,
                                        double gravity, double drag, int maxSteps, double margin) {
        double dx = startPos.x - target.x;
        double dy = startPos.y - target.y;
        double dz = startPos.z - target.z;
        double horizontalDistSq = dx * dx + dz * dz;
        double reach = maxSteps <= 0 ? 200.0 : maxSteps;
        // 水平方向：速度按几何级数衰减，总位移上界 = v0 * (1-drag^reach)/(1-drag)
        double dragSafe = Math.max(0.01, Math.min(0.999, drag));
        double vh = Math.sqrt(vel.x * vel.x + vel.z * vel.z);
        double maxHoriz = vh * (1.0 - Math.pow(dragSafe, reach)) / (1.0 - dragSafe);
        if (horizontalDistSq > (maxHoriz + margin) * (maxHoriz + margin)) return false;
        // 垂直方向：目标必须在投掷物可达的高度带内（上界为初速上抛，下界为重力自由落体）
        double maxRise = vel.y > 0 ? vel.y * dragSafe / (1.0 - dragSafe) : 0.0;
        double maxFall = 0.5 * gravity * reach * reach + Math.max(0, -vel.y) * reach;
        if (dy > maxRise + margin + 2.0 || -dy > maxFall + margin + 2.0) return false;
        return true;
    }

    /**
     * 模拟结果：是否命中、命中点、命中所用 tick 数。
     */
    public static final class HitResult {
        public final boolean hit;
        public final Vec3 point;
        public final int ticks;
        public final Vec3 lastVelocity;
        /** 逐 tick 轨迹采样点（含起点，不含被剔除的终点之后） */
        public final java.util.List<Vec3> path;

        public HitResult(boolean hit, Vec3 point, int ticks, Vec3 lastVelocity) {
            this(hit, point, ticks, lastVelocity, java.util.List.of());
        }

        public HitResult(boolean hit, Vec3 point, int ticks, Vec3 lastVelocity, java.util.List<Vec3> path) {
            this.hit = hit;
            this.point = point;
            this.ticks = ticks;
            this.lastVelocity = lastVelocity;
            this.path = path;
        }
    }

    /**
     * 带轨迹采样的模拟。返回的 {@link HitResult#path} 包含每个 tick 的位置，
     * 供飞行日志与交叉威胁分析使用。
     */
    public static HitResult simulateWithPath(Vec3 startPos, Vec3 startVel, AABB targetBox,
                                             double gravity, double drag, int maxSteps) {
        double px = startPos.x, py = startPos.y, pz = startPos.z;
        double vx = startVel.x, vy = startVel.y, vz = startVel.z;
        int limit = maxSteps <= 0 ? 10000 : Math.min(maxSteps, 10000);
        java.util.List<Vec3> path = new java.util.ArrayList<>(Math.min(limit, 256));
        path.add(startPos);
        double minY = targetBox.minY;

        for (int tick = 1; tick <= limit; tick++) {
            double nx = px + vx, ny = py + vy, nz = pz + vz;
            vx *= drag; vy = vy * drag - gravity; vz *= drag;
            Vec3 next = new Vec3(nx, ny, nz);
            path.add(next);

            if (segmentHitsBoxScalar(px, py, pz, nx, ny, nz, targetBox)) {
                return new HitResult(true, next, tick, new Vec3(vx, vy, vz), path);
            }
            if (ny < minY - 5.0) {
                return new HitResult(false, next, tick, new Vec3(vx, vy, vz), path);
            }
            px = nx; py = ny; pz = nz;
        }
        return new HitResult(false, new Vec3(px, py, pz), limit, new Vec3(vx, vy, vz), path);
    }

    /**
     * 判断一条飞行轨迹在命中玩家之前是否会撞到方块（用于鞘翅躲避防撞墙）。
     * 只检查玩家包围盒之外的点，起点附近（玩家自身位置）跳过。
     */
    public static boolean pathHitsWall(net.minecraft.world.level.Level level,
                                       java.util.List<Vec3> path, AABB playerBox,
                                       int startIndex, int endIndex) {
        if (level == null || path == null || path.size() < 2) return false;
        int end = Math.min(endIndex, path.size() - 1);
        for (int i = Math.max(1, startIndex); i <= end; i++) {
            Vec3 p = path.get(i);
            // 玩家当前包围盒内的点不算墙
            if (playerBox.contains(p)) continue;
            net.minecraft.core.BlockPos bp = net.minecraft.core.BlockPos.containing(p);
            net.minecraft.world.level.block.state.BlockState state = level.getBlockState(bp);
            if (!state.getCollisionShape(level, bp).isEmpty()) return true;
        }
        return false;
    }

    /**
     * 从给定初态模拟投掷物轨迹，判断是否与目标碰撞盒相交。
     *
     * @param startPos     起点
     * @param startVel     初速度
     * @param targetBox    玩家的碰撞盒（世界坐标）
     * @param gravity      重力（默认 0.05）
     * @param drag         空气阻力（默认 0.99）
     * @return 命中结果
     */
    public static HitResult simulate(Vec3 startPos, Vec3 startVel, AABB targetBox,
                                     double gravity, double drag) {
        return simulate(startPos, startVel, targetBox, gravity, drag, MAX_SIM_TICKS);
    }

    /** 可指定最大模拟步数（0 表示不限，内部封顶 10000 防止卡死） */
    public static HitResult simulate(Vec3 startPos, Vec3 startVel, AABB targetBox,
                                     double gravity, double drag, int maxSteps) {
        // 性能：全程用标量局部变量迭代，仅命中/终止时构造 Vec3，避免每步 new 3 个对象
        double px = startPos.x, py = startPos.y, pz = startPos.z;
        double vx = startVel.x, vy = startVel.y, vz = startVel.z;
        int limit = maxSteps <= 0 ? 10000 : Math.min(maxSteps, 10000);
        double minY = targetBox.minY;

        for (int tick = 1; tick <= limit; tick++) {
            double nx = px + vx, ny = py + vy, nz = pz + vz;
            vx *= drag; vy = vy * drag - gravity; vz *= drag;

            if (segmentHitsBoxScalar(px, py, pz, nx, ny, nz, targetBox)) {
                return new HitResult(true, new Vec3(nx, ny, nz), tick, new Vec3(vx, vy, vz));
            }
            if (ny < minY - 5.0) {
                return new HitResult(false, new Vec3(nx, ny, nz), tick, new Vec3(vx, vy, vz));
            }
            px = nx; py = ny; pz = nz;
        }
        return new HitResult(false, new Vec3(px, py, pz), limit, new Vec3(vx, vy, vz));
    }

    /** 标量版线段-AABB 相交，避免构造临时 Vec3/数组 */
    private static boolean segmentHitsBoxScalar(double ax, double ay, double az,
                                                double bx, double by, double bz, AABB box) {
        if (Math.max(ax, bx) < box.minX || Math.min(ax, bx) > box.maxX) return false;
        if (Math.max(ay, by) < box.minY || Math.min(ay, by) > box.maxY) return false;
        if (Math.max(az, bz) < box.minZ || Math.min(az, bz) > box.maxZ) return false;

        double tMin = 0.0, tMax = 1.0;
        double d0 = bx - ax, d1 = by - ay, d2 = bz - az;

        if (Math.abs(d0) < 1e-9) {
            if (ax < box.minX || ax > box.maxX) return false;
        } else {
            double t1 = (box.minX - ax) / d0, t2 = (box.maxX - ax) / d0;
            if (t1 > t2) { double t = t1; t1 = t2; t2 = t; }
            tMin = Math.max(tMin, t1); tMax = Math.min(tMax, t2);
            if (tMin > tMax) return false;
        }
        if (Math.abs(d1) < 1e-9) {
            if (ay < box.minY || ay > box.maxY) return false;
        } else {
            double t1 = (box.minY - ay) / d1, t2 = (box.maxY - ay) / d1;
            if (t1 > t2) { double t = t1; t1 = t2; t2 = t; }
            tMin = Math.max(tMin, t1); tMax = Math.min(tMax, t2);
            if (tMin > tMax) return false;
        }
        if (Math.abs(d2) < 1e-9) {
            if (az < box.minZ || az > box.maxZ) return false;
        } else {
            double t1 = (box.minZ - az) / d2, t2 = (box.maxZ - az) / d2;
            if (t1 > t2) { double t = t1; t1 = t2; t2 = t; }
            tMin = Math.max(tMin, t1); tMax = Math.min(tMax, t2);
            if (tMin > tMax) return false;
        }
        return true;
    }

    /**
     * 判断线段 a->b 是否与轴对齐碰撞盒相交（Liang-Barsky 裁剪的简化版）。
     */
    public static boolean segmentHitsBox(Vec3 a, Vec3 b, AABB box) {
        // 先做快速包围盒剔除
        double minX = Math.min(a.x, b.x), maxX = Math.max(a.x, b.x);
        double minY = Math.min(a.y, b.y), maxY = Math.max(a.y, b.y);
        double minZ = Math.min(a.z, b.z), maxZ = Math.max(a.z, b.z);
        if (maxX < box.minX || minX > box.maxX) return false;
        if (maxY < box.minY || minY > box.maxY) return false;
        if (maxZ < box.minZ || minZ > box.maxZ) return false;

        // slab method
        double tMin = 0.0, tMax = 1.0;
        double[] d = {b.x - a.x, b.y - a.y, b.z - a.z};
        double[] p = {-d[0], -d[1], -d[2]};
        double[] start = {a.x, a.y, a.z};
        double[] lo = {box.minX, box.minY, box.minZ};
        double[] hi = {box.maxX, box.maxY, box.maxZ};

        for (int i = 0; i < 3; i++) {
            if (Math.abs(d[i]) < 1e-9) {
                if (start[i] < lo[i] || start[i] > hi[i]) return false;
            } else {
                double t1 = (lo[i] - start[i]) / d[i];
                double t2 = (hi[i] - start[i]) / d[i];
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                tMin = Math.max(tMin, t1);
                tMax = Math.min(tMax, t2);
                if (tMin > tMax) return false;
            }
        }
        return true;
    }
}
