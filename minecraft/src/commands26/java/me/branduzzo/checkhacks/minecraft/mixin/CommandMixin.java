package me.branduzzo.checkhacks.minecraft.mixin;

import com.mojang.brigadier.CommandDispatcher;
import me.branduzzo.checkhacks.minecraft.NativeCheckHacks;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Commands.class)
abstract class CommandMixin {
    @Inject(method = "registerVanillaCommands", at = @At("TAIL"))
    private static void checkhacks$register(CommandDispatcher<CommandSourceStack> dispatcher,
            Commands.CommandSelection selection, CommandBuildContext context, CallbackInfo info) {
        NativeCheckHacks.register(dispatcher);
    }
}
