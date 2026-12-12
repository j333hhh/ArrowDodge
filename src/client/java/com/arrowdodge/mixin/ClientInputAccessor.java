package com.arrowdodge.mixin;

import net.minecraft.client.player.ClientInput;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 访问 ClientInput 的保护字段 moveVector，供地面躲避注入移动向量 */
@Mixin(ClientInput.class)
public interface ClientInputAccessor {
    @Accessor("moveVector")
    void arrowDodge$setMoveVector(Vec2 vec);
}
