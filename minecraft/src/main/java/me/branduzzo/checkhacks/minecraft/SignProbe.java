package me.branduzzo.checkhacks.minecraft;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;

import java.util.List;

final class SignProbe {
    private SignProbe() {}

    static BlockPos location(ServerPlayer player, int serial) {
        BlockPos origin = player.blockPosition();
        int x = (origin.getX() & ~3) + (serial & 3);
        int z = (origin.getZ() & ~3) + ((serial >> 2) & 3);
        for (int offset = 8; offset < 24; offset++) {
            BlockPos above = new BlockPos(x, origin.getY() + offset, z);
            if (!player.level().isOutsideBuildHeight(above) && player.level().getBlockState(above).isAir()) return above;
            BlockPos below = new BlockPos(x, origin.getY() - offset, z);
            if (!player.level().isOutsideBuildHeight(below) && player.level().getBlockState(below).isAir()) return below;
        }
        return new BlockPos(x, origin.getY(), z);
    }

    static void send(ServerPlayer player, BlockPos position, List<CompoundTag> lines) {
        CompoundTag tag = new CompoundTag();
        tag.put("front_text", side(lines));
        tag.put("back_text", side(List.of()));
        var state = Blocks.OAK_SIGN.defaultBlockState();
        var sign = new SignBlockEntity(position, state);
        sign.setLevel(player.level());
        var data = ClientboundBlockEntityDataPacket.create(sign, (entity, lookup) -> tag);
        var connection = player.connection;
        connection.send(new ClientboundBlockUpdatePacket(position, state));
        connection.send(data);
        connection.send(SignVersion.open(position));
        connection.send(new ClientboundContainerClosePacket(0));
    }

    static void restore(ServerPlayer player, BlockPos position) {
        player.connection.send(new ClientboundBlockUpdatePacket(position, player.level().getBlockState(position)));
    }

    private static CompoundTag side(List<CompoundTag> lines) {
        CompoundTag side = new CompoundTag();
        ListTag messages = new ListTag();
        for (int i = 0; i < 4; i++) messages.add(i < lines.size() ? lines.get(i) : text("text", ""));
        side.put("messages", messages);
        side.putString("color", "black");
        return side;
    }

    static CompoundTag text(String type, String value) {
        CompoundTag text = new CompoundTag();
        text.putString(type, value);
        return text;
    }

    static CompoundTag translate(String key, String fallback) {
        CompoundTag text = text("translate", key);
        text.putString("fallback", fallback);
        return text;
    }
}
