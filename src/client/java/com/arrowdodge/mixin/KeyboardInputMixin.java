package com.arrowdodge.mixin;

import com.arrowdodge.AutoDodgeController;
import com.arrowdodge.ViewHelper;
import com.arrowdodge.ViewPacketController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 KeyboardInput 从按键构造输入之后，注入自动躲避的移动输入。
 *
 * <p>关键修复（连续移动）：本注入改为「按 tick 拉取持续状态」，且仅在确实有躲避动作激活时
 * 才改动输入；无躲避时完全不触碰 keyPresses / moveVector，玩家按住 W 的原版连续移动不受
 * 任何影响。旧实现用一次性消费的 override，会在动作结束的边界遗留半次注入，导致卡顿。
 *
 * <p>合法移动的关键是让服务端与客户端对同一份移动算出相同的世界方向：
 * <ul>
 *   <li>服务端：{@code ServerboundPlayerInputPacket} 只携带布尔 keyPresses，服务端用它加上
 *       {@code ServerboundMovePlayerPacket} 里的 yaw 反算世界方向。{@link LocalPlayerViewMixin}
 *       已把该 yaw 重定向为安全方向 B，因此 input 包发「纯前进」即得到世界方向 B。</li>
 *   <li>客户端：{@code aiStep} 用真实 {@code getYRot()}=A 加 {@code moveVector} 算位移。这里把
 *       moveVector 按角度差 (B - A) 旋转，使本地位移同样朝 B。</li>
 * </ul>
 * 两端一致，产生原版认可的移动包——不设置速度、不发送任何自定义位置包；玩家 yRot 全程不变，
 * 相机与攻击/交互方向完全不受影响。
 *
 * <p>地面躲避不旋转 moveVector（不扭转视角），仅叠加前进输入；玩家原有的左右/跳跃/潜行/冲刺
 * 都保留，避免「只能前进一下」的错觉。
 *
 * <p>角度换算：MC yaw 顺时针为正，{@code moveVector=(strafe, forward)} 中 strafe 向左为正
 * （{@code calculateImpulse(left,right)}）。设 delta = B - A（规范化到 [-180,180]），
 * 则旋转后的输入为 {@code (-sin(delta), cos(delta))}。
 */
@Mixin(KeyboardInput.class)
public class KeyboardInputMixin {

    @Inject(method = "tick()V", at = @At("TAIL"))
    private void arrowDodge$applyDodgeInput(CallbackInfo ci) {
        // 无躲避动作：完全不干预原版输入，保证按住 W 连续移动。
        if (!AutoDodgeController.isInputOverrideActive()) return;

        KeyboardInput self = (KeyboardInput) (Object) this;
        Input prev = self.keyPresses;
        boolean jump = AutoDodgeController.isJumpRequested() || prev.jump();

        boolean flying = ViewPacketController.isFlightOverride();
        if (flying) {
            // 飞行转向：input 包发纯前进（配合发包 yaw=安全方向 B，服务端解析出世界方向 B），
            // 保留玩家跳跃/潜行/冲刺；左右在纯前进语义下清空，避免方向冲突。
            self.keyPresses = new Input(
                    true, false, false, false,
                    jump, prev.shift(), prev.sprint());

            // 本地 moveVector 按 (安全朝向 - 真实朝向) 角度差旋转，使本地在真实 yRot 下
            // 算出的位移也朝安全方向，与服务端一致。
            float strafe = 0.0f;
            float forward = 1.0f;
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null) {
                float realYaw = player.getYRot();
                float safeYaw = ViewPacketController.getOverrideYawMc();
                double deltaDeg = ViewHelper.normalizeAngleDeg((double) safeYaw - realYaw);
                double delta = Math.toRadians(deltaDeg);
                strafe = (float) -Math.sin(delta);
                forward = (float) Math.cos(delta);
            }
            ((ClientInputAccessor) self).arrowDodge$setMoveVector(new Vec2(strafe, forward));
        } else {
            // 地面躲避：不动 moveVector（不扭转视角），只在前进维度上保证为 true，
            // 并完整保留玩家自己的左右/后退/潜行/冲刺，避免「移动被锁死、只动一下」的错觉。
            if (!prev.forward()) {
                self.keyPresses = new Input(
                        true, prev.backward(), prev.left(), prev.right(),
                        jump, prev.shift(), prev.sprint());
            } else if (jump != prev.jump()) {
                self.keyPresses = new Input(
                        true, prev.backward(), prev.left(), prev.right(),
                        jump, prev.shift(), prev.sprint());
            }
            // 玩家已按前进且无需额外跳跃时，keyPresses 与 moveVector 完全保持原版，零干预。
        }
    }
}
