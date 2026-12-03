package org.shipwrights.seeice.mixin;

import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import org.shipwrights.seeice.IcebergShips;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void seeice$tick(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        IcebergShips.tick((ServerLevel) (Object) this, hasTimeLeft);
    }
}
