package me.branduzzo.checkhacks.minecraft;

import com.mojang.brigadier.arguments.ArgumentType;
import net.minecraft.commands.arguments.StringArgument;

final class CommandArguments {
    static ArgumentType<String> word() { return StringArgument.word(); }
    static ArgumentType<String> greedy() { return StringArgument.greedyString(); }
}
