package geiler.addons.client.module.impl;

/** Focused behavior checks for Hide Particles' enable clear and particle submission gate. */
public final class HideAllParticlesChecks {
	private HideAllParticlesChecks() { }

	public static void main(String[] args) {
		int[] clearCalls = {0};
		check(HideAllParticlesModule.clearExistingParticlesOnEnable(() -> clearCalls[0]++)
			&& clearCalls[0] == 1,
			"enabling Hide Particles clears existing particles once when the engine is available");
		check(!HideAllParticlesModule.clearExistingParticlesOnEnable(null) && clearCalls[0] == 1,
			"enabling Hide Particles safely skips the clear when the engine is unavailable");
		check(HideAllParticlesModule.shouldCancelNewParticle(true, true)
			&& !HideAllParticlesModule.shouldCancelNewParticle(false, true)
			&& !HideAllParticlesModule.shouldCancelNewParticle(true, false),
			"the ParticleEngine add hook cancels new particles only while Hide Particles and Hide All are on");
		HideAllParticlesModule particles = HideAllParticlesModule.INSTANCE;
		check(particles.booleanSettings().size() == 3
			&& particles.booleanSettings().get(0).value()
			&& !particles.booleanSettings().get(1).value() && !particles.booleanSettings().get(2).value(),
			"Hide All defaults on, so an already enabled module keeps hiding everything; the new switches default off");
		check(!particles.shouldCancelNewParticle() && !particles.shouldCancelBlockBreaking()
			&& !particles.shouldCancelCreatedParticle(net.minecraft.core.particles.ParticleTypes.EXPLOSION),
			"a disabled Hide Particles module cancels nothing");
		check(HideAllParticlesModule.isExplosionParticle(net.minecraft.core.particles.ParticleTypes.EXPLOSION)
			&& HideAllParticlesModule.isExplosionParticle(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER)
			&& HideAllParticlesModule.isExplosionParticle(net.minecraft.core.particles.ParticleTypes.GUST)
			&& HideAllParticlesModule.isExplosionParticle(net.minecraft.core.particles.ParticleTypes.GUST_EMITTER_LARGE)
			&& !HideAllParticlesModule.isExplosionParticle(net.minecraft.core.particles.ParticleTypes.POOF),
			"the Explosions switch covers exactly the four explosion and gust particle types");
		check(BlazeSlayerModule.isBlazeVisual(net.minecraft.core.particles.ParticleTypes.FLAME)
			&& BlazeSlayerModule.isBlazeVisual(net.minecraft.core.particles.ParticleTypes.LARGE_SMOKE)
			&& BlazeSlayerModule.isBlazeVisual(net.minecraft.core.particles.ParticleTypes.LAVA)
			&& BlazeSlayerModule.isBlazeVisual(net.minecraft.core.particles.ParticleTypes.SOUL_FIRE_FLAME)
			&& !BlazeSlayerModule.isBlazeVisual(net.minecraft.core.particles.ParticleTypes.CRIT)
			&& !BlazeSlayerModule.isBlazeVisual(net.minecraft.core.particles.ParticleTypes.EXPLOSION),
			"Blaze Slayer Hide Visuals covers fire, smoke and lava particles but not hit particles");
		check(BlazeSlayerModule.withinHideRange(new double[] {0, 64, 0}, 10, 70, -10)
			&& !BlazeSlayerModule.withinHideRange(new double[] {0, 64, 0}, 40, 64, 0)
			&& !BlazeSlayerModule.withinHideRange(null, 0, 64, 0),
			"Blaze visuals hide only near the boss, and only while a fight is on");
		check(!BlazeSlayerModule.INSTANCE.hidesParticle(net.minecraft.core.particles.ParticleTypes.FLAME, 0, 0, 0)
			&& !BlazeSlayerModule.INSTANCE.hidesFire(1), "a disabled Blaze Slayer hides nothing");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
