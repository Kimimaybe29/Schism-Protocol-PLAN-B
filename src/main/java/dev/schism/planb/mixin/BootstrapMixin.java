package dev.schism.planb.mixin;

import dev.schism.planb.realm.Worker;
import net.minecraft.server.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only the host owns process-wide output streams. */
@Mixin(Bootstrap.class)
abstract class BootstrapMixin {
    @Inject(method = "wrapStreams", at = @At("HEAD"), cancellable = true)
    private static void schism$leaveHostStreamsAlone(CallbackInfo ci) {
        if (!Worker.id().equals("host")) ci.cancel();
    }
}
