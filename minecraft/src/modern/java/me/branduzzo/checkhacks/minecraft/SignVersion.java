package me.branduzzo.checkhacks.minecraft;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.world.level.block.entity.SignTextSlot;

final class SignVersion {
    static ClientboundOpenSignEditorPacket open(BlockPos pos) { return new ClientboundOpenSignEditorPacket(pos, SignTextSlot.FRONT); }
    static boolean front(ServerboundSignUpdatePacket packet) { return packet.slot() == SignTextSlot.FRONT; }
    static BlockPos position(ServerboundSignUpdatePacket packet) { return packet.pos(); }
    static String[] lines(ServerboundSignUpdatePacket packet) { return packet.lines().toArray(String[]::new); }
}
