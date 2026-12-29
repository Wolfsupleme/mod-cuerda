package com.ejemplo.cuerda;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/** Comandos (/cuerda unir, /cuerda soltar) y eventos del servidor. */
public class EventosCuerda {

    @SubscribeEvent
    public void alRegistrarComandos(RegisterCommandsEvent evento) {
        CommandDispatcher<CommandSourceStack> dispatcher = evento.getDispatcher();
        dispatcher.register(Commands.literal("cuerda")
                .then(Commands.literal("unir")
                        .then(Commands.argument("jugador", EntityArgument.player())
                                .executes(ctx -> {
                                    ServerPlayer yo = ctx.getSource().getPlayerOrException();
                                    ServerPlayer otro = EntityArgument.getPlayer(ctx, "jugador");
                                    String error = Cuerda.unir(yo, otro);
                                    if (error != null) {
                                        ctx.getSource().sendFailure(Component.literal(error));
                                        return 0;
                                    }
                                    ctx.getSource().sendSuccess(
                                            () -> Component.literal(otro.getName().getString() + " se unió a la cuerda."),
                                            true);
                                    return 1;
                                })))
                .then(Commands.literal("soltar")
                        .executes(ctx -> {
                            ServerPlayer yo = ctx.getSource().getPlayerOrException();
                            Cuerda.soltar(yo.getUUID());
                            ctx.getSource().sendSuccess(() -> Component.literal("Saliste de la cuerda."), true);
                            return 1;
                        })));
    }

    @SubscribeEvent
    public void alCerrarSesion(PlayerEvent.PlayerLoggedOutEvent evento) {
        Cuerda.soltar(evento.getEntity().getUUID());
    }

    @SubscribeEvent
    public void alTerminarTick(TickEvent.ServerTickEvent evento) {
        if (evento.phase == TickEvent.Phase.END) {
            Cuerda.tick(evento.getServer());
        }
    }
}
