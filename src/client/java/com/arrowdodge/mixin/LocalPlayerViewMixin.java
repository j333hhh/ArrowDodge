package com.arrowdodge.mixin;

import com.arrowdodge.ViewPacketController;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 飞行转向的发包视角控制（tweakeroo 式视角解耦）。
 *
 * <p>关键：玩家真实的 {@code yRot} 全程不被修改——相机、准星、攻击/交互方向完全不受影响。
 * 仅在原版构造移动包（{@code sendPosition()} 中的 PosRot/Rot）时，把写入包的 yaw 重定向为
 * 安全方向：服务端因此认为玩家朝向安全方向 B。
 *
 * <p>与之配套，{@link KeyboardInputMixin} 会把移动输入向量按 (真实朝向 A - 安全朝向 B)
 * 的角度差旋转，使本地 aiStep 在真实 yRot=A 下算出的世界位移同样朝 B。于是：
 * <ul>
 *   <li>服务端：yaw=B + 纯前进输入 → 世界方向 B；</li>
 *   <li>客户端：yaw=A + 旋转后的输入 → 世界方向 B；</li>
 * </ul>
 * 两者一致，移动包对服务端合法，且玩家看到的视角纹丝不动。
 *
 * <p>redirect 覆盖 sendPosition 内所有 getYRot()：包括 yaw 差计算、PosRot/Rot 构造，以及
 * yRotLast 更新。这样 yRotLast 记录的是安全朝向，下一次平滑变化时只产生小幅度的旋转包；
 * 躲避结束解除覆写后，redirect 恢复返回真实 yRot，yaw 差变大，原版会自然发出恢复朝向的旋转包。
 */
@Mixin(LocalPlayer.class)
public class LocalPlayerViewMixin {

    @Redirect(method = "sendPosition", at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;getYRot()F"))
    private float arrowDodge$packetYaw(LocalPlayer player) {
        return ViewPacketController.isFlightOverride()
                ? ViewPacketController.getOverrideYawMc()
                : player.getYRot();
    }
}
