package com.ejemplo.cuerda;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/** Canal de red del mod: el servidor envía la forma de las cuerdas a los clientes. */
public final class Red {
    private static final String VERSION = "1";

    public static final SimpleChannel CANAL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(CuerdaMod.MOD_ID, "principal"),
            () -> VERSION,
            VERSION::equals,
            VERSION::equals);

    private Red() {}

    public static void registrar() {
        CANAL.registerMessage(0, PaqueteCuerdas.class,
                PaqueteCuerdas::codificar,
                PaqueteCuerdas::decodificar,
                PaqueteCuerdas::manejar);
    }
}
