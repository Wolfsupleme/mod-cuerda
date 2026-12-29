package com.ejemplo.cuerda;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cuerda 3D en cadena: hasta 4 jugadores. Cada jugador queda atado
 * al siguiente de la lista, con una distancia máxima de 2 bloques.
 * El servidor calcula la física y envía el movimiento a los clientes.
 */
public final class Cuerda {
    /** Longitud exacta de la cuerda entre dos jugadores consecutivos, en bloques. */
    public static final double LONGITUD = 2.0;
    /** Máximo de jugadores en una misma cuerda. */
    public static final int MAX_JUGADORES = 4;

    /** Qué tan fuerte tira la cuerda al estirarse. */
    private static final double RIGIDEZ = 0.25;
    /** Qué tanto frena la velocidad de separación. */
    private static final double AMORTIGUACION = 0.5;
    /** Altura desde los pies donde sale la cuerda (pecho del jugador). */
    private static final double ALTURA_ANCLA = 1.0;
    /** Número de partículas a lo largo de cada tramo. */
    private static final int PUNTOS_VISIBLES = 8;

    /** Cada jugador apunta a la lista compartida de su cuerda. */
    private static final Map<UUID, List<UUID>> CUERDAS = new HashMap<>();

    private Cuerda() {}

    /**
     * Une a "otro" al final de la cuerda de "yo". Si "yo" no tiene cuerda,
     * se crea una nueva. Devuelve null si todo salió bien, o el motivo del error.
     */
    public static String unir(ServerPlayer yo, ServerPlayer otro) {
        if (yo.getUUID().equals(otro.getUUID())) {
            return "No puedes atarte a ti mismo.";
        }
        if (CUERDAS.containsKey(otro.getUUID())) {
            return otro.getName().getString() + " ya está en una cuerda.";
        }
        List<UUID> cuerda = CUERDAS.get(yo.getUUID());
        if (cuerda == null) {
            cuerda = new ArrayList<>();
            cuerda.add(yo.getUUID());
            CUERDAS.put(yo.getUUID(), cuerda);
        } else if (cuerda.size() >= MAX_JUGADORES) {
            return "La cuerda ya tiene " + MAX_JUGADORES + " jugadores.";
        }
        cuerda.add(otro.getUUID());
        CUERDAS.put(otro.getUUID(), cuerda);
        return null;
    }

    /** Saca a un jugador de su cuerda. Si quedan menos de 2, la cuerda se deshace. */
    public static void soltar(UUID jugador) {
        List<UUID> cuerda = CUERDAS.remove(jugador);
        if (cuerda == null) {
            return;
        }
        cuerda.remove(jugador);
        if (cuerda.size() < 2) {
            for (UUID restante : cuerda) {
                CUERDAS.remove(restante);
            }
        }
    }

    /** Llamado una vez por tick del servidor. */
    public static void tick(MinecraftServer servidor) {
        // Cada cuerda se procesa una sola vez, aunque haya varias entradas apuntando a ella.
        Set<List<UUID>> vistas = Collections.newSetFromMap(new IdentityHashMap<>());
        for (List<UUID> cuerda : CUERDAS.values()) {
            if (!vistas.add(cuerda)) {
                continue;
            }
            for (int i = 0; i < cuerda.size() - 1; i++) {
                ServerPlayer a = servidor.getPlayerList().getPlayer(cuerda.get(i));
                ServerPlayer b = servidor.getPlayerList().getPlayer(cuerda.get(i + 1));
                if (a == null || b == null || a.level() != b.level()) {
                    continue;
                }
                resolver(a, b);
                dibujar(a, b);
            }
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
