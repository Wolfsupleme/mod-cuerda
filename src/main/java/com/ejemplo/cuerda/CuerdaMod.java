package com.ejemplo.cuerda;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;

@Mod(CuerdaMod.MOD_ID)
public class CuerdaMod {
    public static final String MOD_ID = "cuerdamod";

    public CuerdaMod() {
        MinecraftForge.EVENT_BUS.register(new EventosCuerda());
        Red.registrar();
    }
}
