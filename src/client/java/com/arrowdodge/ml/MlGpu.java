package com.arrowdodge.ml;

/**
 * 训练加速探测。
 * 尝试检测 OpenCL 运行时（gpu 加速）；若不可用则回退到 ForkJoinPool 多线程 CPU 并行。
 * 这里不引入额外依赖，只做能力探测与线程数建议，避免运行期 NoClassDefFoundError。
 */
public final class MlGpu {
    private MlGpu() {}

    private static final Boolean OPENCL_AVAILABLE = detect();

    private static Boolean detect() {
        // OpenCL 在标准 Minecraft 客户端不保证可用；保守判定为不可用。
        // 保留该方法便于未来接入 JOCL 等库时一行切换。
        return false;
    }

    public static boolean hasOpenCl() {
        return OPENCL_AVAILABLE;
    }

    /** 根据配置与硬件给出建议并行线程数 */
    public static int resolveThreads(int configured) {
        if (configured > 0) return configured;
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    /** 供 UI 展示的加速模式描述 */
    public static String accelLabel(boolean gpuAccelRequested) {
        if (gpuAccelRequested && hasOpenCl()) return "OpenCL GPU";
        return "CPU 多线程 (" + resolveThreads(0) + ")";
    }
}
