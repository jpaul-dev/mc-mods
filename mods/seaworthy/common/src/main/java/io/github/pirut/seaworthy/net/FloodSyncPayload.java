package io.github.pirut.seaworthy.net;

import io.github.pirut.seaworthy.Seaworthy;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Server measurements. Anchors are plot coordinates so clients never depend on scan order. */
public record FloodSyncPayload(UUID ship, List<Reading> readings) implements CustomPacketPayload {
    public record Reading(long anchor, float volume, int leaks, int pumps, float netRate) {}

    public static final Type<FloodSyncPayload> TYPE = new Type<>(Seaworthy.id("flood_v2"));
    public static final int MAX_ENTRIES = 4096;

    public static final StreamCodec<FriendlyByteBuf, FloodSyncPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeUUID(p.ship);
                buf.writeVarInt(p.readings.size());
                for (Reading r : p.readings) {
                    buf.writeLong(r.anchor);
                    buf.writeFloat(r.volume);
                    buf.writeVarInt(r.leaks);
                    buf.writeVarInt(r.pumps);
                    buf.writeFloat(r.netRate);
                }
            },
            buf -> {
                UUID ship = buf.readUUID();
                int n = buf.readVarInt();
                if (n < 0 || n > MAX_ENTRIES) throw new IllegalArgumentException("Invalid compartment count: " + n);
                List<Reading> readings = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    Reading r = new Reading(buf.readLong(), buf.readFloat(), buf.readVarInt(), buf.readVarInt(), buf.readFloat());
                    if (!Float.isFinite(r.volume) || !Float.isFinite(r.netRate) || r.volume < 0 || r.leaks < 0 || r.pumps < 0) {
                        throw new IllegalArgumentException("Invalid flood reading");
                    }
                    readings.add(r);
                }
                return new FloodSyncPayload(ship, readings);
            });

    @Override
    public Type<FloodSyncPayload> type() {
        return TYPE;
    }
}
