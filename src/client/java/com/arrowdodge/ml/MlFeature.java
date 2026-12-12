package com.arrowdodge.ml;

import com.arrowdodge.ProjectileAnalysis;
import com.arrowdodge.ProjectileKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * 机器学习样本的特征向量与标签。
 * 特征全部来自客户端可观测数据（发射方式 + 高速靠近威胁 + 玩家运动状态），
 * 用于训练轻量模型改进「命中判定」与「躲避方向」。
 */
public final class MlFeature {
    /** 输入特征维度 */
    public static final int INPUTS = 15;
    /** 输出维度：0=命中概率，1=躲避方向相对来向法线的角度偏移(-1..1) */
    public static final int OUTPUTS = 2;

    public final float[] in = new float[INPUTS];
    public final float[] out = new float[OUTPUTS];
    /** 样本元数据（不参与训练，写数据集便于人工核对） */
    public String kind = "";
    public String source = "";
    public String dodgeAction = "none";
    public boolean highSpeed;
    public long tick;

    MlFeature() {}

    /**
     * 从一次投掷物预测构造样本。标签（out）默认来自预测值，
     * 实际命中结果由 {@link #applyOutcome(boolean, double)} 覆盖。
     */
    public static MlFeature from(ProjectileAnalysis a, LocalPlayer player, long tick) {
        MlFeature f = new MlFeature();
        f.tick = tick;
        f.kind = a.kind.name();
        f.source = a.sourceName == null ? "" : a.sourceName;

        Vec3 pos = a.position;
        Vec3 vel = a.velocity;
        Vec3 ppos = player.position();
        Vec3 pv = player.getDeltaMovement();

        double speed = vel.length();
        f.highSpeed = speed > 1.6;

        double dx = pos.x - ppos.x, dy = pos.y - ppos.y, dz = pos.z - ppos.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

        // 归一化到大致 [-1,1]，与训练时保持一致
        f.in[0] = clamp(speed / 3.0);
        f.in[1] = clamp(vel.x / 3.0);
        f.in[2] = clamp(vel.y / 3.0);
        f.in[3] = clamp(vel.z / 3.0);
        f.in[4] = clamp(dx / 32.0);
        f.in[5] = clamp(dy / 32.0);
        f.in[6] = clamp(dz / 32.0);
        f.in[7] = clamp(dist / 64.0);
        f.in[8] = (float) (a.kind.hasGravity() ? 1.0 : 0.0);
        f.in[9] = clamp(a.kind.drag());
        f.in[10] = kindCode(a.kind) / 16.0f;
        f.in[11] = 0.0f; // 武器力量推断槽（由调用方 WeaponInference 选择填充）
        f.in[12] = clamp(pv.length() / 2.0);
        f.in[13] = a.ticksToHit == Integer.MAX_VALUE ? 1.0f : clamp(a.ticksToHit / 60.0f);
        f.in[14] = f.highSpeed ? 1.0f : 0.0f;

        // 初始标签：预测命中=1；躲避方向偏移由来向法线与建议方向夹角计算
        f.out[0] = a.willHit ? 1.0f : 0.0f;
        return f;
    }

    /** 用实际结果覆盖标签：hit=是否真的命中；dodgeOffset=实际采用的躲避方向相对来向法线的归一化偏移 */
    public void applyOutcome(boolean hit, double dodgeOffset) {
        this.out[0] = hit ? 1.0f : 0.0f;
        this.out[1] = clamp(dodgeOffset);
    }

    public void setWeaponPower(int power) {
        this.in[11] = Math.min(1.0f, power / 5.0f);
    }

    private static float clamp(double v) {
        if (v > 1.0) return 1.0f;
        if (v < -1.0) return -1.0f;
        return (float) v;
    }

    private static int kindCode(ProjectileKind k) {
        return switch (k) {
            case ARROW -> 1;
            case SPECTRAL_ARROW -> 2;
            case TRIDENT -> 3;
            case FIREBALL -> 4;
            case SMALL_FIREBALL -> 5;
            case WITHER_SKULL -> 6;
            case WIND_CHARGE -> 7;
            case ENDER_PEARL -> 8;
            case POTION -> 9;
            case SNOWBALL -> 10;
            case EGG -> 11;
            case LLAMA_SPIT -> 12;
            case SHULKER_BULLET -> 13;
            case XP_BOTTLE -> 14;
            default -> 15;
        };
    }
}
