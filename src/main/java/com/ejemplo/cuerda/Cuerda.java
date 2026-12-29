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
 * Cuerda 3D hecha de puntos. Cada jugador se conecta al nudo central con un tramo
 * de 2 bloques (máximo 4 jugadores). Cada tramo tiene varios segmentos cuyos puntos
 * tienen peso y se mueven con física. Si un punto cae dentro de un bloque, se empuja
 * a la cara más cercana. Así la cuerda se enrolla y se dobla como una cuerda real,
 * y el nudo tampoco atraviesa bloques.
 * El servidor calcula la física y envía el movimiento a los clientes.
 */
public final class Cuerda {
    /** Longitud máxima de cada tramo, desde el jugador hasta el nudo, en bloques. */
    public static final double LONGITUD = 2.0;
    /** Máximo de jugadores (tramos) en un mismo nudo. */
    public static final int MAX_JUGADORES = 4;

    /** Segmentos por tramo. Cada tramo tiene SEGMENTOS - 1 puntos libres. */
    private static final int SEGMENTOS = 8;
    /** Longitud máxima de cada segmento. */
    private static final double LONG_SEGMENTO = LONGITUD / SEGMENTOS;
    /** Pasadas de corrección de restricciones por tick. Más pasadas = cuerda más rígida. */
    private static final int ITERACIONES = 6;

    /** Masa de cada jugador. Igual para todos por ahora. */
    private static final double MASA_JUGADOR = 1.0;
    /** Masa del nudo central. */
    private static final double MASA_NUDO = 0.5;
    /** Masa de cada punto de la cuerda. Ligera para que se enrolle con facilidad. */
    private static final double MASA_CUERDA = 0.2;
    /** Fracción de velocidad que se conserva cada tick. Menos de 1 = fricción del aire. */
    private static final double AMORTIGUACION = 0.98;
    /** Gravedad de los puntos y del nudo, en bloques por tick. */
    private static final double GRAVEDAD = -0.04;
    /** Altura desde los pies donde sale cada tramo (pecho del jugador). */
    private static final double ALTURA_ANCLA = 1.0;
    /** Máximo de empuje que un tramo puede dar a un jugador por tick. */
    private static final double TIRON_MAX = 0.5;
    /** Distancia extra al empujar un punto fuera de un bloque, para no quedar pegado. */
    private static final double EPS = 0.01;
    /** Partículas por segmento al dibujar. */
    private static final int PUNTOS_POR_SEGMENTO = 2;

    /** Cada jugador apunta a su nudo. */
    private static final Map<UUID, Nudo> NUDO_DE = new HashMap<>();
    /** Todos los nudos activos, para procesarlos una sola vez por tick. */
    private static final Set<Nudo> NUDOS = new HashSet<>();

    private Cuerda() {}

    /** Un tramo de cuerda: los puntos libres entre el jugador y el nudo, y sus posiciones anteriores. */
    private static final class Tramo {
        final Vec3[] pts = new Vec3[SEGMENTOS - 1];
        final Vec3[] prev = new Vec3[SEGMENTOS - 1];
    }

    /** Un nudo central con sus jugadores, sus tramos y su posición. */
    private static final class Nudo {
        final List<UUID> jugadores = new ArrayList<>();
        final Map<UUID, Tramo> tramos = new HashMap<>();
        Vec3 centro;
        Vec3 centroPrev;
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
            Vec3 medio = ancla(yo).lerp(ancla(otro), 0.5);
            nudo.centro = medio;
            nudo.centroPrev = medio;
            nudo.jugadores.add(yo.getUUID());
            nudo.tramos.put(yo.getUUID(), nuevoTramo(ancla(yo), medio));
            NUDOS.add(nudo);
            NUDO_DE.put(yo.getUUID(), nudo);
        } else if (nudo.jugadores.size() >= MAX_JUGADORES) {
            return "El nudo ya tiene " + MAX_JUGADORES + " jugadores.";
        }
        nudo.jugadores.add(otro.getUUID());
        nudo.tramos.put(otro.getUUID(), nuevoTramo(ancla(otro), nudo.centro));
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
        nudo.tramos.remove(jugador);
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
            activos.removeIf(s -> s.level() != nivel);
            if (activos.size() < 2) {
                continue;
            }

            int n = activos.size();
            Tramo[] tramos = new Tramo[n];
            Vec3[] anclasIni = new Vec3[n];
            Vec3[] anclas = new Vec3[n];
            boolean completo = true;
            for (int i = 0; i < n; i++) {
                tramos[i] = nudo.tramos.get(activos.get(i).getUUID());
                completo &= tramos[i] != null;
                anclasIni[i] = ancla(activos.get(i));
                anclas[i] = anclasIni[i];
            }
            if (!completo) {
                continue;
            }

            integrar(nudo, tramos);
            for (int it = 0; it < ITERACIONES; it++) {
                for (int i = 0; i < n; i++) {
                    resolverTramo(nivel, nudo, tramos[i], anclas, i);
                }
            }

            for (int i = 0; i < n; i++) {
                ServerPlayer p = activos.get(i);
                Vec3 tiron = anclas[i].subtract(anclasIni[i]);
                if (tiron.length() > TIRON_MAX) {
                    tiron = tiron.normalize().scale(TIRON_MAX);
                }
                if (tiron.lengthSqr() > 0) {
                    p.setDeltaMovement(p.getDeltaMovement().add(tiron));
                    p.connection.send(new ClientboundSetEntityMotionPacket(p));
                }
                dibujarTramo(nivel, anclas[i], tramos[i], nudo.centro);
            }
            nivel.sendParticles(ParticleTypes.FLAME,
                    nudo.centro.x, nudo.centro.y, nudo.centro.z, 2, 0.05, 0.05, 0.05, 0);
        }
    }

    /** Verlet: cada punto sigue su velocidad implícita (posición - anterior) más la gravedad. */
    private static void integrar(Nudo nudo, Tramo[] tramos) {
        Vec3 vCentro = nudo.centro.subtract(nudo.centroPrev).scale(AMORTIGUACION);
        nudo.centroPrev = nudo.centro;
        nudo.centro = nudo.centro.add(vCentro).add(0, GRAVEDAD, 0);
        for (Tramo t : tramos) {
            for (int j = 0; j < t.pts.length; j++) {
                Vec3 v = t.pts[j].subtract(t.prev[j]).scale(AMORTIGUACION);
                t.prev[j] = t.pts[j];
                t.pts[j] = t.pts[j].add(v).add(0, GRAVEDAD, 0);
            }
        }
    }

    /**
     * Corrige un tramo: restricciones de distancia entre sus puntos y colisión con bloques.
     * Actualiza la posición del jugador (en anclas[i]) y del nudo central.
     */
    private static void resolverTramo(ServerLevel nivel, Nudo nudo, Tramo t, Vec3[] anclas, int i) {
        Vec3[] c = new Vec3[SEGMENTOS + 1];
        double[] inv = new double[SEGMENTOS + 1];
        c[0] = anclas[i];
        inv[0] = 1.0 / MASA_JUGADOR;
        for (int j = 1; j < SEGMENTOS; j++) {
            c[j] = t.pts[j - 1];
            inv[j] = 1.0 / MASA_CUERDA;
        }
        c[SEGMENTOS] = nudo.centro;
        inv[SEGMENTOS] = 1.0 / MASA_NUDO;

        for (int j = 0; j < SEGMENTOS; j++) {
            restringir(c, inv, j);
        }

        // Colisión: un punto dentro de un bloque se empuja a la cara más cercana y pierde su velocidad.
        for (int j = 1; j < SEGMENTOS; j++) {
            if (solidoEn(nivel, c[j])) {
                c[j] = salirDeBloque(c[j]);
                t.prev[j - 1] = c[j];
            }
        }
        if (solidoEn(nivel, c[SEGMENTOS])) {
            c[SEGMENTOS] = salirDeBloque(c[SEGMENTOS]);
            nudo.centroPrev = c[SEGMENTOS];
        }

        anclas[i] = c[0];
        for (int j = 1; j < SEGMENTOS; j++) {
            t.pts[j - 1] = c[j];
        }
        nudo.centro = c[SEGMENTOS];
    }

    /**
     * Restricción de distancia máxima entre c[j] y c[j+1]. La cuerda puede aflojarse,
     * pero no estirarse más de LONG_SEGMENTO. Repartida según la masa de cada punto.
     */
    private static void restringir(Vec3[] c, double[] inv, int j) {
        Vec3 a = c[j];
        Vec3 b = c[j + 1];
        Vec3 d = b.subtract(a);
        double dist = d.length();
        if (dist <= LONG_SEGMENTO || dist < 1.0E-9) {
            return;
        }
        double exceso = (dist - LONG_SEGMENTO) / dist;
        double suma = inv[j] + inv[j + 1];
        c[j] = a.add(d.scale(exceso * inv[j] / suma));
        c[j + 1] = b.subtract(d.scale(exceso * inv[j + 1] / suma));
    }

    private static boolean solidoEn(ServerLevel nivel, Vec3 punto) {
        BlockPos pos = new BlockPos(Mth.floor(punto.x), Mth.floor(punto.y), Mth.floor(punto.z));
        BlockState estado = nivel.getBlockState(pos);
        return !estado.getCollisionShape(nivel, pos).isEmpty();
    }

    /** Empuja un punto dentro de un bloque hasta la cara más cercana. */
    private static Vec3 salirDeBloque(Vec3 p) {
        int bx = Mth.floor(p.x);
        int by = Mth.floor(p.y);
        int bz = Mth.floor(p.z);
        double[] distancias = {
                p.x - bx, bx + 1 - p.x,
                p.y - by, by + 1 - p.y,
                p.z - bz, bz + 1 - p.z
        };
        int menor = 0;
        for (int k = 1; k < distancias.length; k++) {
            if (distancias[k] < distancias[menor]) {
                menor = k;
            }
        }
        switch (menor) {
            case 0: return new Vec3(bx - EPS, p.y, p.z);
            case 1: return new Vec3(bx + 1 + EPS, p.y, p.z);
            case 2: return new Vec3(p.x, by - EPS, p.z);
            case 3: return new Vec3(p.x, by + 1 + EPS, p.z);
            case 4: return new Vec3(p.x, p.y, bz - EPS);
            default: return new Vec3(p.x, p.y, bz + 1 + EPS);
        }
    }

    private static Tramo nuevoTramo(Vec3 inicio, Vec3 fin) {
        Tramo t = new Tramo();
        for (int j = 1; j < SEGMENTOS; j++) {
            Vec3 p = inicio.lerp(fin, (double) j / SEGMENTOS);
            t.pts[j - 1] = p;
            t.prev[j - 1] = p;
        }
        return t;
    }

    private static Vec3 ancla(ServerPlayer p) {
        return p.position().add(0, ALTURA_ANCLA, 0);
    }

    private static void dibujarTramo(ServerLevel nivel, Vec3 ancla, Tramo t, Vec3 centro) {
        List<Vec3> pts = new ArrayList<>(SEGMENTOS + 1);
        pts.add(ancla);
        for (Vec3 p : t.pts) {
            pts.add(p);
        }
        pts.add(centro);
        for (int i = 0; i < pts.size() - 1; i++) {
            Vec3 a = pts.get(i);
            Vec3 b = pts.get(i + 1);
            for (int j = 0; j < PUNTOS_POR_SEGMENTO; j++) {
                Vec3 p = a.lerp(b, (double) j / PUNTOS_POR_SEGMENTO);
                nivel.sendParticles(ParticleTypes.SMOKE, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            }
        }
    }
}
