package dev.schism.planb.mixin;

import dev.schism.planb.PlanB;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class ControlsMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void schism$key(long window, int action, KeyEvent key, CallbackInfo ci) {
        if (PlanB.key(window, action, key)) ci.cancel();
    }
}
