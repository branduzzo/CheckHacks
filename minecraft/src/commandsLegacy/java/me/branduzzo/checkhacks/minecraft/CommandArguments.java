package me.branduzzo.checkhacks.minecraft;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;

final class CommandArguments {
    static ArgumentType<String> word() { return StringArgumentType.word(); }
    static ArgumentType<String> greedy() { return StringArgumentType.greedyString(); }
}
