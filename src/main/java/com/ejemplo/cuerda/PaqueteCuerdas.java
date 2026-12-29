package com.ejemplo.cuerda;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Forma de todas las cuerdas en un tick: cada cuerda es una lista de puntos en orden. */
public final class PaqueteCuerdas {
    final List<List<Vec3>> cuerdas;

    public PaqueteCuerdas(List<List<Vec3>> cuerdas) {
        this.cuerdas = cuerdas;
    }

    static void codificar(PaqueteCuerdas m, FriendlyByteBuf buf) {
        buf.writeVarInt(m.cuerdas.size());
        for (List<Vec3> cuerda : m.cuerdas) {
            buf.writeVarInt(cuerda.size());
            for (Vec3 p : cuerda) {
                buf.writeFloat((float) p.x);
                buf.writeFloat((float) p.y);
                buf.writeFloat((float) p.z);
            }
        }
    }

    static PaqueteCuerdas decodificar(FriendlyByteBuf buf) {
        int numCuerdas = buf.readVarInt();
        List<List<Vec3>> cuerdas = new ArrayList<>(numCuerdas);
        for (int i = 0; i < numCuerdas; i++) {
            int numPuntos = buf.readVarInt();
            List<Vec3> cuerda = new ArrayList<>(numPuntos);
            for (int j = 0; j < numPuntos; j++) {
                cuerda.add(new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()));
            }
            cuerdas.add(cuerda);
        }
        return new PaqueteCuerdas(cuerdas);
    }

    static void manejar(PaqueteCuerdas m, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context ctx = supplier.get();
        ctx.enqueueWork(() -> ClienteCuerdas.actualizar(m.cuerdas));
        ctx.setPacketHandled(true);
    }
}
