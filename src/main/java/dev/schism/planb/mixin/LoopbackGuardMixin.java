package dev.schism.planb.mixin;

import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The localhost-only observer never follows server-directed redirects or asset downloads. */
@Mixin(ClientCommonPacketListenerImpl.class)
abstract class LoopbackGuardMixin {
    @Shadow @Final protected Connection connection;

    @Inject(method = "handleTransfer", at = @At("HEAD"), cancellable = true)
    private void rejectRedirect(ClientboundTransferPacket p, CallbackInfo ci) {
        if (!Boolean.getBoolean("schism.planb.external")) return;
        ci.cancel();
        connection.disconnect(Component.literal("Plan B localhost verification does not follow transfers"));
    }

    @Inject(method = "handleResourcePackPush", at = @At("HEAD"), cancellable = true)
    private void rejectAssetDownload(ClientboundResourcePackPushPacket p, CallbackInfo ci) {
        if (!Boolean.getBoolean("schism.planb.external")) return;
        ci.cancel();
        connection.disconnect(Component.literal("Plan B localhost verification does not download server resource packs"));
    }
}
