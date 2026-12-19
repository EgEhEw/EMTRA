package com.egehew.emtra.sound;

import com.egehew.emtra.render.EmtraClientConfig;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.EXTEfx;
import org.lwjgl.openal.EXTThreadLocalContext;

import java.util.HashMap;
import java.util.Map;

/**
 * Combines cabin muffle with SPR's last direct and reverb coefficients for each Minecraft source.
 * The sound and render threads share this state and the scratch filter. OpenAL copies the scratch filter's
 * coefficients onto the source at attachment time.
 */
public final class RemasteredSoundFilters {

	private static final Map<Integer, Source> SOURCES = new HashMap<>();
	/** Time constant of the glide toward SPR's latest values; SPR updates every 3 ticks (150 ms) by default. */
	private static final float SMOOTH_SECONDS = 0.12F;
	private static long context;
	private static int scratchFilter;
	private static volatile boolean anySmoothing;

	private RemasteredSoundFilters() {
	}

	/** Lock-free check so the render thread skips synchronized + OpenAL when no source is gliding. */
	public static boolean hasSmoothing() {
		return anySmoothing;
	}

	public static synchronized void register(int source) {
		final long current = currentContext();
		if (current == 0) {
			return;
		}
		if (context != current) {
			context = current;
			scratchFilter = 0;
			SOURCES.clear();
			anySmoothing = false;
		}
		SOURCES.put(source, new Source());
	}

	public static synchronized void delete(int[] sources) {
		if (context != 0 && currentContext() == context) {
			for (final int source : sources) {
				SOURCES.remove(source);
			}
			if (SOURCES.isEmpty()) {
				anySmoothing = false;
				if (scratchFilter != 0) {
					EXTEfx.alDeleteFilters(scratchFilter);
					scratchFilter = 0;
				}
			}
		}
		AL10.alDeleteSources(sources);
	}

	public static synchronized void attachDirect(int source, int parameter, int originalFilter, float gain, float gainHF) {
		final Source state = gameSource(source);
		if (state == null || parameter != EXTEfx.AL_DIRECT_FILTER || originalFilter == EXTEfx.AL_FILTER_NULL) {
			AL11.alSourcei(source, parameter, originalFilter);
			return;
		}
		if (state.hasDirect && EmtraClientConfig.SMOOTH_SPR_UPDATES) {
			// A moving sound's re-evaluation: glide there in smooth() instead of jumping (an audible click).
			state.directTargetGain = gain;
			state.directTargetGainHF = gainHF;
			state.hasDirectTarget = true;
			state.smoothing = true;
			anySmoothing = true;
			return;
		}
		state.hasDirect = true;
		state.directGain = gain;
		state.directGainHF = gainHF;
		state.hasDirectTarget = false;
		AL11.alSourcei(source, parameter, state.neutral() ? originalFilter : combined(state, gain, gainHF));
	}

	public static synchronized void attachSend(int source, int parameter, int slot, int index, int originalFilter, float gain, float gainHF) {
		final Source state = gameSource(source);
		if (state == null || parameter != EXTEfx.AL_AUXILIARY_SEND_FILTER || index < 0 || index >= state.sendSlot.length) {
			AL11.alSource3i(source, parameter, slot, index, originalFilter);
			return;
		}
		if (state.sendSlot[index] != 0 && slot != 0 && state.sendSlot[index] == slot && EmtraClientConfig.SMOOTH_SPR_UPDATES) {
			state.sendTargetGain[index] = gain;
			state.sendTargetGainHF[index] = gainHF;
			state.hasSendTarget[index] = true;
			state.smoothing = true;
			anySmoothing = true;
			return;
		}
		state.hasSendTarget[index] = false;
		state.sendSlot[index] = slot;
		state.sendGain[index] = gain;
		state.sendGainHF[index] = gainHF;
		AL11.alSource3i(source, parameter, slot, index, state.neutral() || slot == 0 ? originalFilter : combined(state, gain, gainHF));
	}

	/**
	 * SPR re-evaluates moving sounds every few ticks and sets the new filter coefficients at once. OpenAL does not
	 * interpolate a changed low-pass, so each step is an audible click where the result varies (walls, tunnels).
	 * Glides every source toward SPR's latest values.
	 */
	public static synchronized void smooth(float seconds) {
		if (!anySmoothing || context == 0 || seconds <= 0 || currentContext() != context) {
			return;
		}
		final float step = 1 - (float) Math.exp(-seconds / SMOOTH_SECONDS);
		boolean stillAny = false;
		for (final Map.Entry<Integer, Source> entry : SOURCES.entrySet()) {
			final Source state = entry.getValue();
			if (!state.smoothing) {
				continue;
			}
			final int source = entry.getKey();
			if (!AL10.alIsSource(source)) {
				state.smoothing = false;
				state.hasDirectTarget = false;
				for (int i = 0; i < state.hasSendTarget.length; i++) {
					state.hasSendTarget[i] = false;
				}
				continue;
			}
			boolean moving = false;
			if (state.hasDirectTarget && state.hasDirect) {
				final float nextGain = state.directGain + (state.directTargetGain - state.directGain) * step;
				final float nextGainHF = state.directGainHF + (state.directTargetGainHF - state.directGainHF) * step;
				if (Math.abs(state.directTargetGain - nextGain) < 0.002F && Math.abs(state.directTargetGainHF - nextGainHF) < 0.002F) {
					state.directGain = state.directTargetGain;
					state.directGainHF = state.directTargetGainHF;
					state.hasDirectTarget = false;
				} else {
					state.directGain = nextGain;
					state.directGainHF = nextGainHF;
					moving = true;
				}
				AL11.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, combined(state, state.directGain, state.directGainHF));
			}
			for (int i = 0; i < state.sendSlot.length; i++) {
				if (!state.hasSendTarget[i]) {
					continue;
				}
				final int slot = state.sendSlot[i];
				if (slot == 0) {
					state.hasSendTarget[i] = false;
					continue;
				}
				final float targetGain = state.sendTargetGain[i];
				final float targetGainHF = state.sendTargetGainHF[i];
				final float nextGain = state.sendGain[i] + (targetGain - state.sendGain[i]) * step;
				final float nextGainHF = state.sendGainHF[i] + (targetGainHF - state.sendGainHF[i]) * step;
				if (Math.abs(targetGain - nextGain) < 0.002F && Math.abs(targetGainHF - nextGainHF) < 0.002F) {
					state.sendGain[i] = targetGain;
					state.sendGainHF[i] = targetGainHF;
					state.hasSendTarget[i] = false;
				} else {
					state.sendGain[i] = nextGain;
					state.sendGainHF[i] = nextGainHF;
					moving = true;
				}
				AL11.alSource3i(source, EXTEfx.AL_AUXILIARY_SEND_FILTER, slot, i, combined(state, state.sendGain[i], state.sendGainHF[i]));
			}
			state.smoothing = moving;
			stillAny |= moving;
		}
		anySmoothing = stillAny;
	}

	/** Highest OpenAL source ID currently registered by Minecraft's sound engine. */
	static synchronized int maxSourceId() {
		int max = 0;
		for (final Integer id : SOURCES.keySet()) {
			if (id != null && id > max) {
				max = id;
			}
		}
		return max;
	}

	/** Updates a registered source. Returns true once SPR owns its direct filter. */
	static synchronized boolean update(int source, float cabinGain, float cabinHF) {
		final Source state = SOURCES.get(source);
		if (state == null || context == 0 || currentContext() != context) {
			return false;
		}
		if (state.cabinGain != cabinGain || state.cabinHF != cabinHF) {
			state.cabinGain = cabinGain;
			state.cabinHF = cabinHF;
			if (state.hasDirect) {
				AL11.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, combined(state, state.directGain, state.directGainHF));
			}
			for (int i = 0; i < state.sendSlot.length; i++) {
				final int slot = state.sendSlot[i];
				if (slot != 0) {
					AL11.alSource3i(source, EXTEfx.AL_AUXILIARY_SEND_FILTER, slot, i, combined(state, state.sendGain[i], state.sendGainHF[i]));
				}
			}
		}
		return state.hasDirect;
	}

	private static Source gameSource(int source) {
		final Source state = SOURCES.get(source);
		// Simple Voice Chat can use the same numeric source IDs in a separate thread-local context.
		return state != null && context != 0 && currentContext() == context ? state : null;
	}

	private static long currentContext() {
		if (ALC.getCapabilities().ALC_EXT_thread_local_context) {
			final long local = EXTThreadLocalContext.alcGetThreadContext();
			if (local != 0) {
				return local;
			}
		}
		return ALC10.alcGetCurrentContext();
	}

	private static int combined(Source state, float gain, float gainHF) {
		if (scratchFilter == 0) {
			scratchFilter = EXTEfx.alGenFilters();
			EXTEfx.alFilteri(scratchFilter, EXTEfx.AL_FILTER_TYPE, EXTEfx.AL_FILTER_LOWPASS);
		}
		EXTEfx.alFilterf(scratchFilter, EXTEfx.AL_LOWPASS_GAIN, clamp(gain * state.cabinGain));
		EXTEfx.alFilterf(scratchFilter, EXTEfx.AL_LOWPASS_GAINHF, clamp(gainHF * state.cabinHF));
		return scratchFilter;
	}

	private static float clamp(float value) {
		return Math.max(0, Math.min(1, value));
	}

	private static final class Source {
		private boolean hasDirect;
		private float directGain;
		private float directGainHF;
		private boolean hasDirectTarget;
		private float directTargetGain;
		private float directTargetGainHF;
		private final int[] sendSlot = new int[4];
		private final float[] sendGain = new float[4];
		private final float[] sendGainHF = new float[4];
		private final boolean[] hasSendTarget = new boolean[4];
		private final float[] sendTargetGain = new float[4];
		private final float[] sendTargetGainHF = new float[4];
		private boolean smoothing;
		private float cabinGain = 1;
		private float cabinHF = 1;

		private boolean neutral() {
			return cabinGain == 1 && cabinHF == 1;
		}
	}
}
