package io.github.pirut.seaworthy.neoforge.mixin;

import io.github.pirut.seaworthy.sable.ShipTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Sable lets open pipes draw from the parent world. Inside a dry hold that can create a water
 * source at the outlet while the bilge pump is trying to drain it. Use the original plot position
 * because the compatibility hook can temporarily change outputPos to world coordinates.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.fluids.OpenEndedPipe", remap = false)
public abstract class OpenEndedPipeMixin {
    @Shadow private Level world;
    @Shadow private BlockPos outputPos;
    @Unique private BlockPos seaworthy$intake;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void seaworthy$rememberIntake(CallbackInfo ci) {
        seaworthy$intake = outputPos;
    }

    @Inject(method = "removeFluidFromSpace", at = @At("HEAD"), cancellable = true, require = 0)
    private void seaworthy$keepSeaOutside(boolean simulate, CallbackInfoReturnable<FluidStack> ci) {
        if (world != null && seaworthy$intake != null && ShipTracker.insideHold(world, seaworthy$intake)
                && world.getBlockState(seaworthy$intake).isAir()) {
            ci.setReturnValue(FluidStack.EMPTY);
        }
    }
}
