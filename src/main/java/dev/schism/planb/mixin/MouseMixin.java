package dev.schism.planb.mixin;

import dev.schism.planb.PlanB;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(MouseHandler.class)
abstract class MouseMixin {
    @Redirect(method = "turnPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void schism$turn(LocalPlayer host, double yaw, double pitch) {
        if (!PlanB.turn(yaw, pitch)) host.turn(yaw, pitch);
    }
}
