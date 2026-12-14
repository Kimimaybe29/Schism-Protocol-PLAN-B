package dev.schism.planb.mixin;

import dev.schism.planb.PlanB;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class ClientMixin {
    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void schism$noHostAttack(CallbackInfoReturnable<Boolean> ci) {
        if (PlanB.hasView()) ci.setReturnValue(false);
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void schism$suppressHostAttack(boolean held, CallbackInfo ci) {
        if (PlanB.hasView()) ci.cancel();
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void schism$suppressHostUse(CallbackInfo ci) {
        if (PlanB.hasView()) ci.cancel();
    }
    @Inject(method = "tick", at = @At("TAIL"))
    private void schism$tick(CallbackInfo ci) { PlanB.tick((Minecraft)(Object)this); }

    @Inject(method = "close", at = @At("HEAD"))
    private void schism$close(CallbackInfo ci) { PlanB.close(); }
}
