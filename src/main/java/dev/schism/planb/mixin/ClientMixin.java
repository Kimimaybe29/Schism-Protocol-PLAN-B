package dev.schism.planb.mixin;

import dev.schism.planb.PlanB;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class ClientMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void schism$tick(CallbackInfo ci) { PlanB.tick((Minecraft)(Object)this); }

    @Inject(method = "close", at = @At("HEAD"))
    private void schism$close(CallbackInfo ci) { PlanB.close(); }
}
