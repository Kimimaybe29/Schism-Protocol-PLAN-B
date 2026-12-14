package dev.schism.planb.mixin;

import dev.schism.planb.PlanB;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
abstract class HostMovementMixin extends ClientInput {
    @Inject(method = "tick", at = @At("TAIL"))
    private void schism$neutralHost(CallbackInfo ci) {
        if (PlanB.hasView()) {
            keyPresses = Input.EMPTY;
            moveVector = Vec2.ZERO;
        }
    }
}
