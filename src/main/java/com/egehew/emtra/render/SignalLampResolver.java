package com.egehew.emtra.render;

import com.egehew.emtra.duck.IMtrSignalLink;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalHead;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.mc.BlockSignalBox;
import com.egehew.emtra.signal.mc.client.EmtraSignalClientCache;
import org.mtr.mapping.holder.BlockEntity;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.World;
import org.mtr.mod.block.BlockSignalBase;

import java.util.EnumMap;
import java.util.WeakHashMap;

/** Render-thread lookup shared by MTR and optional MAGIC signal renderers. */
public final class SignalLampResolver {
	private static final WeakHashMap<SignalAspectConfig, EnumMap<SignalHead, SignalAspectConfig>> LAYOUTS = new WeakHashMap<>();

	private SignalLampResolver() {}

	// Sync replaces the parsed config. Cache only independent copies for other physical layouts.
	public static SignalAspectConfig forHead(SignalAspectConfig config, SignalHead head) {
		if (head == SignalHead.UNKNOWN || config.customEnabled && config.head() == head) return config;
		return LAYOUTS.computeIfAbsent(config, ignored -> new EnumMap<>(SignalHead.class))
				.computeIfAbsent(head, key -> key.adapt(config));
	}

	public static long resolveLinkedBox(World world, BlockPos signalPos, BlockSignalBase.BlockEntityBase entity, boolean isBackSide) {
		if ((Object) entity instanceof IMtrSignalLink) {
			final long explicit = ((IMtrSignalLink) (Object) entity).emtra$getLinkedSignalBox(isBackSide);
			if (explicit != IMtrSignalLink.NO_LINK) {
				return explicit;
			}
		}
		// Direct Create-style mounting: any classic MTR signal placed on top of a Signal Box
		// (directly or up to 8 blocks up a signal pole / stacked signal post) follows that Signal Box automatically!
		for (int dy = 1; dy <= 8; dy++) {
			final BlockPos below = signalPos.down(dy);
			final Object belowBlock = world.getBlockState(below).getBlock().data;
			if (belowBlock instanceof BlockSignalBox) {
				return below.asLong();
			}
			if (!(belowBlock instanceof BlockSignalBase)
					&& !BlockSignalBox.isPoleBlock(belowBlock)) {
				break;
			}
		}
		return IMtrSignalLink.NO_LINK;
	}

	public static SignalState resolveBoxState(World world, long boxPosLong) {
		final EmtraSignalClientCache.BoxClientState cached = EmtraSignalClientCache.getBoxState(boxPosLong);
		if (cached != null) {
			return cached.state;
		}
		final BlockEntity rawBe = world.getBlockEntity(BlockPos.fromLong(boxPosLong));
		if (rawBe != null && rawBe.data instanceof BlockSignalBox.BlockEntity) {
			return ((BlockSignalBox.BlockEntity) rawBe.data).getSignalState();
		}
		return SignalState.INVALID;
	}

	public static SignalAspectConfig resolveAspectConfig(World world, long boxPosLong) {
		final EmtraSignalClientCache.BoxClientState cached = EmtraSignalClientCache.getBoxState(boxPosLong);
		if (cached != null && cached.parsedAspectConfig != null) {
			return cached.parsedAspectConfig;
		}
		final BlockEntity rawBe = world.getBlockEntity(BlockPos.fromLong(boxPosLong));
		if (rawBe != null && rawBe.data instanceof BlockSignalBox.BlockEntity) {
			return ((BlockSignalBox.BlockEntity) rawBe.data).getParsedAspectConfig();
		}
		return SignalAspectConfig.DEFAULT;
	}
}
