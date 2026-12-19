package me.branduzzo.checkhacks.minecraft;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;

final class SignVersion {
    static ClientboundOpenSignEditorPacket open(BlockPos pos) { return new ClientboundOpenSignEditorPacket(pos, true); }
    static boolean front(ServerboundSignUpdatePacket packet) { return packet.isFrontText(); }
    static BlockPos position(ServerboundSignUpdatePacket packet) { return packet.getPos(); }
    static String[] lines(ServerboundSignUpdatePacket packet) { return packet.getLines(); }
}
