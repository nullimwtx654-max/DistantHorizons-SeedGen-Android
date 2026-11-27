package com.seibel.distanthorizons.neoforge.mixins.client;

import com.seibel.distanthorizons.core.config.Config;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caps effective real-world Minecraft/Sodium chunk render distance (default 6 chunks)
 * so Distant Horizons + Native SeedGen handles the extended 32-chunk horizon cheaply.
 */
@Mixin(Options.class)
public abstract class MixinOptions
{
	@Inject(method = "getEffectiveRenderDistance", at = @At("RETURN"), cancellable = true)
	private void dh$capRealRenderDistance(CallbackInfoReturnable<Integer> cir)
	{
		if (!Config.Client.quickEnableRendering.get())
		{
			return;
		}
		int cap = Config.Client.Advanced.Graphics.Quality.realRenderDistanceCap.get();
		if (cap > 0 && cir.getReturnValueI() > cap)
		{
			cir.setReturnValue(cap);
		}
	}
}
