package dev.schism.planb.mixin;

import dev.schism.planb.PlanB;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
abstract class HudMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void schism$overlay(GuiGraphicsExtractor gui, DeltaTracker delta, CallbackInfo ci) {
        PlanB.render(gui);
    }

    @Inject(method = "extractHotbarAndDecorations", at = @At("HEAD"), cancellable = true)
    private void schism$replaceHostHotbar(GuiGraphicsExtractor gui, DeltaTracker delta, CallbackInfo ci) {
        if (PlanB.hasView()) ci.cancel();
    }
}
