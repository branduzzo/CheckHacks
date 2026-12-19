package me.branduzzo.checkhacks.minecraft.mixin;

import me.branduzzo.checkhacks.minecraft.NativeCheckHacks;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonPacketListenerImpl.class)
abstract class ResourcePackMixin {
    @Inject(method = "handleResourcePackResponse", at = @At("TAIL"))
    private void checkhacks$pack(ServerboundResourcePackPacket packet, CallbackInfo info) {
        if ((Object) this instanceof ServerGamePacketListenerImpl gameplay) {
            NativeCheckHacks.packStatus(gameplay.player, packet);
        }
    }
}
