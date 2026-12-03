package org.shipwrights.seeice.mixin;

import net.minecraft.server.MinecraftServer;
import org.shipwrights.seeice.IcebergShips;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @Inject(method = "stopServer", at = @At("HEAD"))
    private void seeice$stop(CallbackInfo ci) {
        IcebergShips.abortAll();
    }
}
