package com.egehew.emtra.render;

import org.mtr.libraries.com.logisticscraft.occlusionculling.cache.OcclusionCache;

import java.util.Arrays;

/**
 * Sparse 16x16x16 paged {@link OcclusionCache} with O(1) generation-based reset.
 * <p>
 * Logisticscraft's default {@code ArrayOcclusionCache} allocates {@code (reach * 2)^3 / 4} bytes
 * (33.5 MB at render distance 16, 268 MB at render distance 32) and runs {@code Arrays.fill} across
 * the entire buffer on every occlusion pass. This cache allocates 1 KB pages lazily only for touched
 * 16^3 regions and resets in O(1) by incrementing an epoch counter, keeping memory in L2/L3 cache.
 * <p>
 * Encoding matches {@code ArrayOcclusionCache}: {@code 0 = unknown, 1 = visible (or transparent),
 * 2 = hidden (or opaque)}. Single-thread use per instance.
 */
public final class SparseOcclusionCache implements OcclusionCache {

	private static final int PAGE_SHIFT = 4;
	private static final int PAGE_MASK = 15;
	private static final int PAGE_BYTES = 1024; // 16 * 16 * 16 * 2 bits / 8
	private static final int MAX_RETAINED_PAGES = 16384; // 16 MB upper cap avoids full-wipe GC churn at high speed

	private final int reachX2;
	private final int pagesPerAxis;
	private final int pagesPerPlane;
	private final byte[][] pages;
	private final int[] pageEpoch;

	private int epoch = 1;
	private int allocatedPages;

	private byte[] lastPage;
	private int lastPageIdx = -1;
	private int lastEntry;
	private int lastShift;

	public SparseOcclusionCache(int reach) {
		final int clampedReach = Math.max(16, reach);
		this.reachX2 = clampedReach * 2;
		this.pagesPerAxis = (this.reachX2 + PAGE_MASK) >> PAGE_SHIFT;
		this.pagesPerPlane = this.pagesPerAxis * this.pagesPerAxis;
		final int totalPages = this.pagesPerPlane * this.pagesPerAxis;
		this.pages = new byte[totalPages][];
		this.pageEpoch = new int[totalPages];
	}

	public int getReachX2() {
		return reachX2;
	}

	@Override
	public void resetCache() {
		if (allocatedPages > MAX_RETAINED_PAGES) {
			Arrays.fill(pages, null);
			Arrays.fill(pageEpoch, 0);
			allocatedPages = 0;
			epoch = 1;
		} else {
			epoch++;
			if (epoch == Integer.MAX_VALUE) {
				Arrays.fill(pageEpoch, 0);
				epoch = 1;
			}
		}
		lastPage = null;
		lastPageIdx = -1;
	}

	@Override
	public int getState(int x, int y, int z) {
		if (x < 0 || y < 0 || z < 0 || x >= reachX2 || y >= reachX2 || z >= reachX2) {
			lastPage = null;
			lastPageIdx = -1;
			return 0;
		}
		final int pIdx = (x >> PAGE_SHIFT) * pagesPerPlane + (y >> PAGE_SHIFT) * pagesPerAxis + (z >> PAGE_SHIFT);
		final int local = ((x & PAGE_MASK) << 8) | ((y & PAGE_MASK) << 4) | (z & PAGE_MASK);
		lastPageIdx = pIdx;
		lastEntry = local >> 2;
		lastShift = (local & 3) << 1;

		final byte[] page = pages[pIdx];
		if (page == null) {
			lastPage = null;
			return 0;
		}
		if (pageEpoch[pIdx] != epoch) {
			Arrays.fill(page, (byte) 0);
			pageEpoch[pIdx] = epoch;
			lastPage = page;
			return 0;
		}
		lastPage = page;
		return (page[lastEntry] >>> lastShift) & 3;
	}

	@Override
	public void setVisible(int x, int y, int z) {
		setBits(x, y, z, 1);
	}

	@Override
	public void setHidden(int x, int y, int z) {
		setBits(x, y, z, 2);
	}

	@Override
	public void setLastVisible() {
		setLastBits(1);
	}

	@Override
	public void setLastHidden() {
		setLastBits(2);
	}

	private void setBits(int x, int y, int z, int value) {
		if (x < 0 || y < 0 || z < 0 || x >= reachX2 || y >= reachX2 || z >= reachX2) {
			return;
		}
		final int pIdx = (x >> PAGE_SHIFT) * pagesPerPlane + (y >> PAGE_SHIFT) * pagesPerAxis + (z >> PAGE_SHIFT);
		final int local = ((x & PAGE_MASK) << 8) | ((y & PAGE_MASK) << 4) | (z & PAGE_MASK);
		final byte[] page = obtainPage(pIdx);
		page[local >> 2] |= (byte) (value << ((local & 3) << 1));
	}

	private void setLastBits(int value) {
		final int pIdx = lastPageIdx;
		if (pIdx < 0) {
			return;
		}
		byte[] page = lastPage;
		if (page == null) {
			page = obtainPage(pIdx);
			lastPage = page;
		}
		page[lastEntry] |= (byte) (value << lastShift);
	}

	private byte[] obtainPage(int pIdx) {
		byte[] page = pages[pIdx];
		if (page == null) {
			page = new byte[PAGE_BYTES];
			pages[pIdx] = page;
			pageEpoch[pIdx] = epoch;
			allocatedPages++;
		} else if (pageEpoch[pIdx] != epoch) {
			Arrays.fill(page, (byte) 0);
			pageEpoch[pIdx] = epoch;
		}
		return page;
	}
}
