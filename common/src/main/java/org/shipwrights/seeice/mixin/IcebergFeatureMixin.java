package org.shipwrights.seeice.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.IcebergFeature;
import net.minecraft.world.level.levelgen.feature.configurations.BlockStateConfiguration;
import org.shipwrights.seeice.IcebergShips;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(IcebergFeature.class)
public abstract class IcebergFeatureMixin {
    @Inject(method = "place", at = @At("RETURN"))
    private void seeice$noteIceberg(FeaturePlaceContext<BlockStateConfiguration> context,
                                    CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) return;
        BlockPos origin = context.origin();
        IcebergShips.noteGenerated(context.level().getLevel(),
            new BlockPos(origin.getX(), context.chunkGenerator().getSeaLevel(), origin.getZ()));
    }
}
