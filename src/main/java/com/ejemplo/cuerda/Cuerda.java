package com.ejemplo.cuerda;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cuerda 3D con un nudo central. Cada jugador se conecta al nudo con un tramo
 * de 2 bloques (máximo 4 jugadores). El nudo tiene masa propia y se mueve con
 * la tensión. Cuando un tramo se estira, se frena la velocidad que lo estira
 * (con un poco de rebote), así que la cuerda oscila como péndulo.
 * El servidor calcula la física y envía el movimiento a los clientes.
 */
public final class Cuerda {
    /** Longitud de cada tramo, desde el jugador hasta el nudo, en bloques. */
    public static final double LONGITUD = 2.0;
    /** Máximo de jugadores (tramos) en un mismo nudo. */
    public static final int MAX_JUGADORES = 4;

    /** Masa de cada jugador. Igual para todos por ahora. */
    private static final double MASA_JUGADOR = 1.0;
    /** Masa del nudo. Menor que la de un jugador, para que se mueva más. */
    private static final double MASA_NUDO = 0.5;
    /** Rebote al tensarse: 0 = sin rebote, 1 = rebote completo. */
    private static final double REBOTE = 0.3;
    /** Corrección suave de posición para que la cuerda no se estire con el tiempo. */
    private static final double RIGIDEZ = 0.25;
    /** Fricción del nudo: fracción de su velocidad que conserva cada tick. */
    private static final double FRENO_NUDO = 0.9;
    /** Gravedad que actúa sobre el nudo, en bloques por tick. */
    private static final double GRAVEDAD_NUDO = -0.04;
    /** Altura desde los pies donde sale cada tramo (pecho del jugador). */
    private static final double ALTURA_ANCLA = 1.0;
    /** Número de partículas a lo largo de cada tramo. */
    private static final int PUNTOS_VISIBLES = 8;

    /** Cada jugador apunta a su nudo. */
    private static final Map<UUID, Nudo> NUDO_DE = new HashMap<>();
    /** Todos los nudos activos, para procesarlos una sola vez por tick. */
    private static final Set<Nudo> NUDOS = new HashSet<>();

    private Cuerda() {}

    /** Un nudo con sus jugadores, su posición y su velocidad. */
    private static final class Nudo {
        final List<UUID> jugadores = new ArrayList<>();
        Vec3 posicion;
        Vec3 velocidad = Vec3.ZERO;
    }

    /**
     * Conecta a "otro" al nudo de "yo". Si "yo" no tiene nudo, se crea uno
     * a medio camino entre los dos. Devuelve null si todo salió bien, o el motivo del error.
     */
    public static String unir(ServerPlayer yo, ServerPlayer otro) {
        if (yo.getUUID().equals(otro.getUUID())) {
            return "No puedes atarte a ti mismo.";
        }
        if (NUDO_DE.containsKey(otro.getUUID())) {
            return otro.getName().getString() + " ya está en una cuerda.";
        }
        Nudo nudo = NUDO_DE.get(yo.getUUID());
        if (nudo == null) {
            nudo = new Nudo();
            nudo.posicion = yo.position().add(0, ALTURA_ANCLA, 0)
                    .lerp(otro.position().add(0, ALTURA_ANCLA, 0), 0.5);
            nudo.jugadores.add(yo.getUUID());
            NUDOS.add(nudo);
            NUDO_DE.put(yo.getUUID(), nudo);
        } else if (nudo.jugadores.size() >= MAX_JUGADORES) {
            return "El nudo ya tiene " + MAX_JUGADORES + " jugadores.";
        }
        nudo.jugadores.add(otro.getUUID());
        NUDO_DE.put(otro.getUUID(), nudo);
        return null;
    }

    /** Saca a un jugador de su nudo. Si quedan menos de 2, el nudo se deshace. */
    public static void soltar(UUID jugador) {
        Nudo nudo = NUDO_DE.remove(jugador);
        if (nudo == null) {
            return;
        }
        nudo.jugadores.remove(jugador);
        if (nudo.jugadores.size() < 2) {
            for (UUID restante : nudo.jugadores) {
                NUDO_DE.remove(restante);
            }
            NUDOS.remove(nudo);
        }
    }

    /** Llamado una vez por tick del servidor. */
    public static void tick(MinecraftServer servidor) {
        for (Nudo nudo : NUDOS) {
            List<ServerPlayer> activos = new ArrayList<>();
            for (UUID id : nudo.jugadores) {
                ServerPlayer p = servidor.getPlayerList().getPlayer(id);
                if (p != null) {
                    activos.add(p);
                }
            }
            if (activos.size() < 2) {
                continue;
            }
            ServerLevel nivel = (ServerLevel) activos.get(0).level();
            activos.removeIf(p -> p.level() != nivel);
            if (activos.size() < 2) {
                continue;
            }

            Vec3 k = nudo.posicion;
            Vec3 vk = nudo.velocidad.add(0, GRAVEDAD_NUDO, 0);
            for (ServerPlayer p : activos) {
                Vec3 ancla = p.position().add(0, ALTURA_ANCLA, 0);
                Vec3 d = k.subtract(ancla);
                double dist = d.length();
                if (dist > 1.0E-6) {
                    Vec3 u = d.scale(1.0 / dist); // Del jugador hacia el nudo.
                    double estiramiento = dist - LONGITUD;
                    if (estiramiento > 0) {
                        Vec3 vp = p.getDeltaMovement();

                        // Velocidad con la que el tramo se está estirando (positiva = se alarga).
                        double vrel = vk.subtract(vp).dot(u);
                        if (vrel > 0) {
                            // Impulso que frena el estiramiento, con rebote REBOTE.
                            // Se reparte según la masa: el más liviano se mueve más.
                            double impulso = (1 + REBOTE) * vrel / (1 / MASA_JUGADOR + 1 / MASA_NUDO);
                            vp = vp.add(u.scale(impulso / MASA_JUGADOR));
                            vk = vk.subtract(u.scale(impulso / MASA_NUDO));
                        }

                        // Corrección suave de posición, para que el tramo no se alargue con el tiempo.
                        vp = vp.add(u.scale(estiramiento * RIGIDEZ));
                        vk = vk.subtract(u.scale(estiramiento * RIGIDEZ * 0.5));

                        p.setDeltaMovement(vp);
                        p.connection.send(new ClientboundSetEntityMotionPacket(p));
                    }
                }
                dibujarTramo(nivel, ancla, k);
            }
            nudo.velocidad = vk.scale(FRENO_NUDO);
            nudo.posicion = k.add(nudo.velocidad);
            nivel.sendParticles(ParticleTypes.FLAME,
                    nudo.posicion.x, nudo.posicion.y, nudo.posicion.z, 2, 0.05, 0.05, 0.05, 0);
        }
    }

    private static void dibujarTramo(ServerLevel nivel, Vec3 ancla, Vec3 nudo) {
        for (int i = 0; i <= PUNTOS_VISIBLES; i++) {
            Vec3 p = ancla.lerp(nudo, (double) i / PUNTOS_VISIBLES);
            nivel.sendParticles(ParticleTypes.SMOKE, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        }
    }
}
