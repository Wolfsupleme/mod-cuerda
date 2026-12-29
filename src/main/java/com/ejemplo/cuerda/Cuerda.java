package com.ejemplo.cuerda;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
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
 * de 2 bloques (máximo 4 jugadores). El tramo puede doblarse en las esquinas de
 * los bloques (enredo) y desenredarse cuando la tensión lo libera.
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

    /** Distancia entre muestras al buscar bloques sólidos a lo largo de un tramo. */
    private static final double PASO_BUSQUEDA = 0.1;
    /** Máximo de dobleces (esquinas) por tramo. */
    private static final int MAX_APOYOS = 4;
    /** Máximo de dobleces nuevos por tramo y tick. */
    private static final int MAX_ENREDOS_POR_TICK = 2;

    /** Cada jugador apunta a su nudo. */
    private static final Map<UUID, Nudo> NUDO_DE = new HashMap<>();
    /** Todos los nudos activos, para procesarlos una sola vez por tick. */
    private static final Set<Nudo> NUDOS = new HashSet<>();

    private Cuerda() {}

    /** Un nudo con sus jugadores, su posición, su velocidad y las esquinas donde se enredan sus tramos. */
    private static final class Nudo {
        final List<UUID> jugadores = new ArrayList<>();
        final Map<UUID, List<Vec3>> apoyos = new HashMap<>();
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
        nudo.apoyos.remove(jugador);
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
                List<Vec3> apoyos = nudo.apoyos.computeIfAbsent(p.getUUID(), id -> new ArrayList<>());
                actualizarEnredo(nivel, ancla, k, apoyos);

                List<Vec3> camino = caminoDe(ancla, apoyos, k);
                double estiramiento = longitudCamino(camino) - LONGITUD;
                // Dirección del primer tramo, desde el jugador hacia su primer punto de la cuerda.
                Vec3 u = camino.get(1).subtract(ancla).normalize();
                if (estiramiento > 0 && u.lengthSqr() > 0) {
                    Vec3 vp = p.getDeltaMovement();

                    // Velocidad con la que el tramo se está estirando (positiva = se alarga).
                    double vrel = vk.subtract(vp).dot(u);
                    if (vrel > 0) {
                        // Impulso que frena el estiramiento, con rebote REBOTE.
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
                dibujarCamino(nivel, camino);
            }
            nudo.velocidad = vk.scale(FRENO_NUDO);
            nudo.posicion = k.add(nudo.velocidad);
            nivel.sendParticles(ParticleTypes.FLAME,
                    nudo.posicion.x, nudo.posicion.y, nudo.posicion.z, 2, 0.05, 0.05, 0.05, 0);
        }
    }

    /**
     * Desenreda los dobleces que ya no hacen falta y enreda el tramo si choca con un bloque.
     * Los dobleces son puntos en esquinas de bloques, ordenados desde el jugador hasta el nudo.
     */
    private static void actualizarEnredo(ServerLevel nivel, Vec3 ancla, Vec3 nudo, List<Vec3> apoyos) {
        // Desenredar: quita un doblez si el tramo pasa libre sin él.
        for (int i = apoyos.size() - 1; i >= 0; i--) {
            Vec3 antes = i == 0 ? ancla : apoyos.get(i - 1);
            Vec3 despues = i == apoyos.size() - 1 ? nudo : apoyos.get(i + 1);
            if (libre(nivel, antes, despues)) {
                apoyos.remove(i);
            }
        }

        // Enredar: si un tramo choca con un bloque, dobla la cuerda en una esquina de ese bloque.
        for (int intento = 0; intento < MAX_ENREDOS_POR_TICK && apoyos.size() < MAX_APOYOS; intento++) {
            List<Vec3> camino = caminoDe(ancla, apoyos, nudo);
            boolean enredado = false;
            for (int i = 0; i < camino.size() - 1 && !enredado; i++) {
                Vec3 a = camino.get(i);
                Vec3 b = camino.get(i + 1);
                Vec3 bloqueo = primerBloqueo(nivel, a, b);
                if (bloqueo != null) {
                    Vec3 esquina = mejorEsquina(nivel, a, b, bloqueo);
                    if (esquina != null) {
                        apoyos.add(i, esquina);
                        enredado = true;
                    }
                }
            }
            if (!enredado) {
                break;
            }
        }
    }

    /** Esquina de un bloque que deja pasar el tramo a→esquina→b con el camino más corto. */
    private static Vec3 mejorEsquina(ServerLevel nivel, Vec3 a, Vec3 b, Vec3 bloqueo) {
        int bx = Mth.floor(bloqueo.x);
        int by = Mth.floor(bloqueo.y);
        int bz = Mth.floor(bloqueo.z);
        Vec3 mejor = null;
        double mejorLargo = Double.MAX_VALUE;
        for (int dx = 0; dx <= 1; dx++) {
            for (int dy = 0; dy <= 1; dy++) {
                for (int dz = 0; dz <= 1; dz++) {
                    Vec3 c = new Vec3(bx + dx, by + dy, bz + dz);
                    double largo = a.distanceTo(c) + c.distanceTo(b);
                    if (largo < mejorLargo && libre(nivel, a, c) && libre(nivel, c, b)) {
                        mejor = c;
                        mejorLargo = largo;
                    }
                }
            }
        }
        return mejor;
    }

    /** Primer punto sólido a lo largo del tramo, o null si el tramo está libre. */
    private static Vec3 primerBloqueo(ServerLevel nivel, Vec3 a, Vec3 b) {
        int pasos = pasosPara(a, b);
        for (int i = 1; i < pasos; i++) {
            Vec3 p = a.lerp(b, (double) i / pasos);
            if (solidoEn(nivel, p)) {
                return p;
            }
        }
        return null;
    }

    private static boolean libre(ServerLevel nivel, Vec3 a, Vec3 b) {
        return primerBloqueo(nivel, a, b) == null;
    }

    private static boolean solidoEn(ServerLevel nivel, Vec3 punto) {
        BlockPos pos = new BlockPos(Mth.floor(punto.x), Mth.floor(punto.y), Mth.floor(punto.z));
        BlockState estado = nivel.getBlockState(pos);
        return !estado.getCollisionShape(nivel, pos).isEmpty();
    }

    private static int pasosPara(Vec3 a, Vec3 b) {
        return Math.max(1, (int) Math.ceil(a.distanceTo(b) / PASO_BUSQUEDA));
    }

    /** Camino completo del tramo: jugador, dobleces y nudo. */
    private static List<Vec3> caminoDe(Vec3 ancla, List<Vec3> apoyos, Vec3 nudo) {
        List<Vec3> camino = new ArrayList<>(apoyos.size() + 2);
        camino.add(ancla);
        camino.addAll(apoyos);
        camino.add(nudo);
        return camino;
    }

    private static double longitudCamino(List<Vec3> camino) {
        double total = 0;
        for (int i = 0; i < camino.size() - 1; i++) {
            total += camino.get(i).distanceTo(camino.get(i + 1));
        }
        return total;
    }

    private static void dibujarCamino(ServerLevel nivel, List<Vec3> camino) {
        for (int i = 0; i < camino.size() - 1; i++) {
            Vec3 a = camino.get(i);
            Vec3 b = camino.get(i + 1);
            for (int j = 0; j <= PUNTOS_VISIBLES; j++) {
                Vec3 p = a.lerp(b, (double) j / PUNTOS_VISIBLES);
                nivel.sendParticles(ParticleTypes.SMOKE, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            }
        }
    }
}
