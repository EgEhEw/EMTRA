package com.egehew.emtra.signal;

/**
 * Coordinates singleplayer pause freezing ({@code ESC}, {@code F3+ESC}, and pause-on-lost-focus)
 * across MTR's server {@code Simulator} thread(s) and client renderer without introducing catch-up jumps
 * or timetable deviation on resume.
 *
 * <p>Pure core class (zero Minecraft imports) so dedicated servers always stay unpaused and
 * pause-clock arithmetic can be verified headlessly.
 */
public final class EmtraPauseState {

	private static final Object LOCK = new Object();

	private static volatile boolean clientEnvironment = false;
	private static volatile boolean clockAlignedForWorld = false;
	private static volatile boolean singleplayerPaused = false;
	private static volatile long pauseStartWallMillis = 0L;
	private static volatile long accumulatedPausedMillis = 0L;
	private static volatile boolean justResumedClient = false;

	private EmtraPauseState() {
	}

	/** Called once during Minecraft client startup so integrated singleplayer worlds preserve exact saved train positions. */
	public static void markClientEnvironment() {
		clientEnvironment = true;
	}

	public static boolean isClientEnvironment() {
		return clientEnvironment;
	}

	public static boolean isClockAlignedForWorld() {
		return clockAlignedForWorld;
	}

	/**
	 * Aligns the virtual simulation clock to MTR's saved {@code lastSimulationMillis} when reopening a singleplayer save.
	 * Eliminates offline wall-clock catch-up storms (including MTR's >1h {@code clearVehicles()} wipe and 1000ms ticks)
	 * so every train resumes from its exact saved {@code railProgress}, speed, dwell, and diverted path.
	 *
	 * @return offline gap in milliseconds that was absorbed (or {@code Long.MIN_VALUE} if not aligned)
	 */
	public static long alignToSavedMillis(long savedMillis, long wallNowMillis) {
		if (savedMillis <= 0L) {
			return Long.MIN_VALUE;
		}
		synchronized (LOCK) {
			if (clockAlignedForWorld) {
				return Long.MIN_VALUE;
			}
			clockAlignedForWorld = true;
			final long offlineGap = wallNowMillis - savedMillis;
			accumulatedPausedMillis = offlineGap;
			pauseStartWallMillis = 0L;
			singleplayerPaused = false;
			justResumedClient = false;
			return offlineGap;
		}
	}

	/**
	 * Called from client render &amp; client tick hooks with {@code MinecraftClient.getInstance().isPaused()}.
	 * On dedicated servers this is never called, so {@link #isSingleplayerPaused()} stays {@code false}.
	 */
	public static boolean pollClientPaused(boolean paused) {
		return pollClientPaused(paused, System.currentTimeMillis());
	}

	/** Testable overload accepting an explicit wall-clock timestamp. */
	public static boolean pollClientPaused(boolean paused, long wallNowMillis) {
		if (paused == singleplayerPaused) {
			return paused;
		}
		synchronized (LOCK) {
			if (paused == singleplayerPaused) {
				return paused;
			}
			if (paused) {
				pauseStartWallMillis = wallNowMillis;
				singleplayerPaused = true;
			} else {
				final long start = pauseStartWallMillis;
				if (start > 0L && wallNowMillis > start) {
					accumulatedPausedMillis += (wallNowMillis - start);
				}
				pauseStartWallMillis = 0L;
				singleplayerPaused = false;
				justResumedClient = true;
			}
			return singleplayerPaused;
		}
	}

	public static boolean isSingleplayerPaused() {
		return singleplayerPaused;
	}

	public static boolean consumeJustResumedClient() {
		if (!justResumedClient) {
			return false;
		}
		synchronized (LOCK) {
			if (!justResumedClient) {
				return false;
			}
			justResumedClient = false;
			return true;
		}
	}

	/**
	 * Pause-adjusted wall clock for MTR's {@code Simulator}.
	 * While paused, returns the frozen pause-start virtual timestamp; after unpausing,
	 * subtracts all accumulated pause duration so MTR never executes 1000ms catch-up bursts
	 * or shifts vehicle timetables/deviations.
	 */
	public static long getEffectiveNowMillis() {
		return getEffectiveNowMillis(System.currentTimeMillis());
	}

	/** Testable overload accepting an explicit wall-clock timestamp. */
	public static long getEffectiveNowMillis(long wallNowMillis) {
		synchronized (LOCK) {
			final long base = singleplayerPaused && pauseStartWallMillis > 0L
					? pauseStartWallMillis
					: wallNowMillis;
			return base - accumulatedPausedMillis;
		}
	}

	public static long getAccumulatedPausedMillis() {
		return accumulatedPausedMillis;
	}

	public static void reset() {
		synchronized (LOCK) {
			clockAlignedForWorld = false;
			singleplayerPaused = false;
			pauseStartWallMillis = 0L;
			accumulatedPausedMillis = 0L;
			justResumedClient = false;
		}
	}
}
