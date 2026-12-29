package com.ejemplo.cuerda;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Cuerda 3D entre dos jugadores. El servidor calcula la física y
 * envía el movimiento a los clientes. Cada par se guarda dos veces
 * (A->B y B->A) para buscarlo desde cualquiera de los dos.
 */
public final class Cuerda {
    /** Longitud exacta de la cuerda en bloques (distancia entre jugadores). */
    public static final double LONGITUD = 2.0;

    /** Qué tan fuerte tira la cuerda al estirarse. */
    private static final double RIGIDEZ = 0.25;
    /** Qué tanto frena la velocidad de separación. */
    private static final double AMORTIGUACION = 0.5;
    /** Altura desde los pies donde sale la cuerda (pecho del jugador). */
    private static final double ALTURA_ANCLA = 1.0;
    /** Número de partículas a lo largo de la cuerda. */
    private static final int PUNTOS_VISIBLES = 8;

    private static final Map<UUID, UUID> PAREJAS = new HashMap<>();

    private Cuerda() {}

    public static void vincular(ServerPlayer a, ServerPlayer b) {
        soltar(a.getUUID());
        soltar(b.getUUID());
        PAREJAS.put(a.getUUID(), b.getUUID());
        PAREJAS.put(b.getUUID(), a.getUUID());
    }

    public static void soltar(UUID jugador) {
        UUID otro = PAREJAS.remove(jugador);
        if (otro != null) {
            PAREJAS.remove(otro);
        }
    }

    /** Llamado una vez por tick del servidor. */
    public static void tick(MinecraftServer servidor) {
        for (Map.Entry<UUID, UUID> entrada : PAREJAS.entrySet()) {
            UUID idA = entrada.getKey();
            UUID idB = entrada.getValue();
            // Procesar cada par una sola vez.
            if (idA.compareTo(idB) > 0) {
                continue;
            }
            ServerPlayer a = servidor.getPlayerList().getPlayer(idA);
            ServerPlayer b = servidor.getPlayerList().getPlayer(idB);
            if (a == null || b == null || a.level() != b.level()) {
                continue;
            }
            resolver(a, b);
            dibujar(a, b);
        }
    }

    private static void resolver(ServerPlayer a, ServerPlayer b) {
        Vec3 pa = a.position().add(0, ALTURA_ANCLA, 0);
        Vec3 pb = b.position().add(0, ALTURA_ANCLA, 0);
        Vec3 d = pb.subtract(pa);
        double distancia = d.length();
        if (distancia < 1.0E-6) {
            return;
        }
        double estiramiento = distancia - LONGITUD;
        if (estiramiento <= 0) {
            return; // La cuerda no está tensa: no hay fuerza.
        }

        // Dirección de A hacia B.
        Vec3 n = d.scale(1.0 / distancia);
        Vec3 va = a.getDeltaMovement();
        Vec3 vb = b.getDeltaMovement();

        // Velocidad con la que se están separando (positiva = se alejan).
        double velocidadSeparacion = vb.subtract(va).dot(n);

        // Fuerza de resorte + amortiguación, repartida entre los dos.
        double fuerza = estiramiento * RIGIDEZ + Math.max(0, velocidadSeparacion) * AMORTIGUACION;
        Vec3 empuje = n.scale(fuerza * 0.5);

        a.setDeltaMovement(va.add(empuje));
        b.setDeltaMovement(vb.subtract(empuje));
        a.connection.send(new ClientboundSetEntityMotionPacket(a));
        b.connection.send(new ClientboundSetEntityMotionPacket(b));
    }

    private static void dibujar(ServerPlayer a, ServerPlayer b) {
        ServerLevel nivel = (ServerLevel) a.level();
        Vec3 pa = a.position().add(0, ALTURA_ANCLA, 0);
        Vec3 pb = b.position().add(0, ALTURA_ANCLA, 0);
        for (int i = 0; i <= PUNTOS_VISIBLES; i++) {
            Vec3 p = pa.lerp(pb, (double) i / PUNTOS_VISIBLES);
            nivel.sendParticles(ParticleTypes.SMOKE, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        }
    }
}
