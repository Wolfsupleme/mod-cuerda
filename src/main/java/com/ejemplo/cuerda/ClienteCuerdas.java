package com.ejemplo.cuerda;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;

/**
 * Dibuja las cuerdas en el cliente como tubos 3D con textura trenzada.
 * Solo existe en el cliente: el servidor nunca carga esta clase.
 */
@Mod.EventBusSubscriber(modid = CuerdaMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClienteCuerdas {
    private static final ResourceLocation TEXTURA =
            new ResourceLocation(CuerdaMod.MOD_ID, "textures/entity/cuerda.png");
    /** Lados del tubo. Más lados = cuerda más redonda, pero más polígonos. */
    private static final int LADOS = 8;
    /** Radio de la cuerda en bloques (0.04 = unos 8 cm de grosor). */
    private static final double RADIO = 0.04;
    /** Repeticiones de la textura por bloque de largo. */
    private static final double REPETICION_POR_BLOQUE = 2.0;

    private static volatile List<List<Vec3>> actuales = List.of();

    private ClienteCuerdas() {}

    /** Recibe la forma más reciente de las cuerdas desde el servidor. */
    public static void actualizar(List<List<Vec3>> nuevas) {
        actuales = nuevas;
    }

    @SubscribeEvent
    public static void alRenderizar(RenderLevelStageEvent evento) {
        if (evento.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        List<List<Vec3>> cuerdas = actuales;
        if (cuerdas.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        Vec3 camara = evento.getCamera().getPosition();
        PoseStack.Pose pose = evento.getPoseStack().last();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        RenderType tipo = RenderType.entityCutoutNoCull(TEXTURA);
        VertexConsumer vc = buffers.getBuffer(tipo);

        for (List<Vec3> cuerda : cuerdas) {
            dibujar(mc.level, pose, vc, cuerda, camara);
        }
        buffers.endBatch(tipo);
    }

    private static void dibujar(ClientLevel nivel, PoseStack.Pose pose, VertexConsumer vc,
                                List<Vec3> pts, Vec3 camara) {
        int n = pts.size();
        if (n < 2) {
            return;
        }

        Vec3[][] anillos = new Vec3[n][LADOS];
        Vec3[][] direcciones = new Vec3[n][LADOS];
        int[] luces = new int[n];
        double[] vs = new double[n];
        double distancia = 0;

        for (int i = 0; i < n; i++) {
            Vec3 p = pts.get(i);
            Vec3 antes = pts.get(Math.max(0, i - 1));
            Vec3 despues = pts.get(Math.min(n - 1, i + 1));
            Vec3 tangente = despues.subtract(antes).normalize();
            if (tangente.lengthSqr() == 0) {
                tangente = new Vec3(1, 0, 0);
            }
            // Dos vectores perpendiculares a la cuerda, para formar el círculo del tubo.
            Vec3 referencia = Math.abs(tangente.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
            Vec3 a = tangente.cross(referencia).normalize();
            Vec3 b = tangente.cross(a).normalize();
            for (int s = 0; s < LADOS; s++) {
                double angulo = 2 * Math.PI * s / LADOS;
                Vec3 dir = a.scale(Math.cos(angulo)).add(b.scale(Math.sin(angulo)));
                direcciones[i][s] = dir;
                anillos[i][s] = p.add(dir.scale(RADIO));
            }

            luces[i] = LevelRenderer.getLightColor(nivel,
                    new BlockPos(Mth.floor(p.x), Mth.floor(p.y), Mth.floor(p.z)));
            if (i > 0) {
                distancia += pts.get(i - 1).distanceTo(p);
            }
            vs[i] = distancia * REPETICION_POR_BLOQUE;
        }

        for (int i = 0; i < n - 1; i++) {
            for (int s = 0; s < LADOS; s++) {
                int s2 = (s + 1) % LADOS;
                float u0 = (float) s / LADOS;
                float u1 = (float) (s + 1) / LADOS;
                vertice(vc, pose, anillos[i][s], direcciones[i][s], u0, vs[i], luces[i], camara);
                vertice(vc, pose, anillos[i + 1][s], direcciones[i + 1][s], u0, vs[i + 1], luces[i + 1], camara);
                vertice(vc, pose, anillos[i + 1][s2], direcciones[i + 1][s2], u1, vs[i + 1], luces[i + 1], camara);
                vertice(vc, pose, anillos[i][s2], direcciones[i][s2], u1, vs[i], luces[i], camara);
            }
        }
    }

    private static void vertice(VertexConsumer vc, PoseStack.Pose pose, Vec3 p, Vec3 normal,
                                float u, double v, int luz, Vec3 camara) {
        Vec3 r = p.subtract(camara);
        vc.vertex(pose.pose(), (float) r.x, (float) r.y, (float) r.z)
                .color(255, 255, 255, 255)
                .uv(u, (float) v)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(luz)
                .normal(pose.normal(), (float) normal.x, (float) normal.y, (float) normal.z)
                .endVertex();
    }
}
