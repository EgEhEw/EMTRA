package com.egehew.emtra.signal.mc;

import com.egehew.emtra.duck.IMtrSignalLink;
import com.egehew.emtra.signal.SignalHead;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.World;
import org.mtr.mod.block.BlockSignalBase;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** Reverse lookup for the box editor. Only inspect linked, loaded heads when the UI opens. */
public final class LinkedSignalHeads {
	private static final Set<IMtrSignalLink> HEADS = Collections.newSetFromMap(new WeakHashMap<>());

	private LinkedSignalHeads() {}

	public static synchronized void update(IMtrSignalLink link) {
		if (link.emtra$getLinkedSignalBox(false) == IMtrSignalLink.NO_LINK
				&& link.emtra$getLinkedSignalBox(true) == IMtrSignalLink.NO_LINK) HEADS.remove(link);
		else HEADS.add(link);
	}

	static SignalHead nearest(World world, BlockPos box) {
		final IMtrSignalLink[] candidates;
		synchronized (LinkedSignalHeads.class) {
			candidates = HEADS.toArray(IMtrSignalLink[]::new);
		}
		final long key = box.asLong();
		double nearest = Double.POSITIVE_INFINITY;
		SignalHead found = SignalHead.UNKNOWN;
		for (IMtrSignalLink link : candidates) {
			if (link.emtra$getLinkedSignalBox(false) != key && link.emtra$getLinkedSignalBox(true) != key) continue;
			if (!(link instanceof BlockSignalBase.BlockEntityBase entity)) continue;
			final World owner = entity.getWorld2();
			if (owner == null || owner.data != world.data) continue;
			final BlockPos pos = entity.getPos2();
			final double x = pos.getX() - box.getX(), y = pos.getY() - box.getY(), z = pos.getZ() - box.getZ();
			final double distance = x * x + y * y + z * z;
			if (distance >= nearest) continue;
			final var current = world.getBlockEntity(pos);
			if (current == null || current.data != entity) continue;
			final SignalHead head = SignalHead.detect(world.getBlockState(pos).getBlock().data);
			if (head != SignalHead.UNKNOWN) {
				nearest = distance;
				found = head;
			}
		}
		return found;
	}
}
