package me.branduzzo.checkhacks.minecraft.mixin;

import me.branduzzo.checkhacks.minecraft.NativeCheckHacks;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class ServerMixin {
    @Inject(method = "tickServer", at = @At("TAIL"))
    private void checkhacks$tick(CallbackInfo info) {
        NativeCheckHacks.tick((MinecraftServer) (Object) this);
    }

    @Inject(method = "stopServer", at = @At("TAIL"))
    private void checkhacks$stop(CallbackInfo info) {
        NativeCheckHacks.stop((MinecraftServer) (Object) this);
    }
}
