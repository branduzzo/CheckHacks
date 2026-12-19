package me.branduzzo.checkhacks.minecraft.mixin;

import me.branduzzo.checkhacks.minecraft.NativeCheckHacks;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class SignMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleSignUpdate", at = @At("HEAD"), cancellable = true)
    private void checkhacks$read(ServerboundSignUpdatePacket packet, CallbackInfo info) {
        if (NativeCheckHacks.signResponse(player, packet)) info.cancel();
    }
}
