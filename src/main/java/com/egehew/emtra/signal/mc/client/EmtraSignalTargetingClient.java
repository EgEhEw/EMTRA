package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.mc.EmtraSignalClientHooks.SyncedBoundary;
import com.egehew.emtra.signal.mc.ItemSignalBox;
import com.egehew.emtra.signal.mc.PacketSelectSignalTrack;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.tool.Vector;
import org.mtr.mapping.holder.ClientPlayerEntity;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mod.client.MinecraftClientData;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Client-side ray-to-rail picker mirroring Create's {@code TrackTargetingClient}, enabling placement
 * of Signal Boxes at ANY point along any straight or curved MTR rail (start, middle, or end).
 */
public final class EmtraSignalTargetingClient {

	private static final double MAX_RAY_REACH = 9.0D;
	private static final double MAX_PERP_DIST = 0.9D;
	private static final double RAIL_SURFACE_Y = 0.15D;

	@Nullable
	private static volatile Target currentTarget;

	private EmtraSignalTargetingClient() {
	}

	@Nullable
	public static Target getCurrentTarget() {
		return currentTarget;
	}

	public static void tick() {
		final MinecraftClient client = MinecraftClient.getInstance();
		final ClientPlayerEntity player = client.getPlayerMapped();
		if (player == null || client.getWorldMapped() == null) {
			currentTarget = null;
			return;
		}
		final ItemStack main = player.getMainHandStack();
		final ItemStack off = player.getOffHandStack();
		final boolean holdingUnselected = (main.getItem().data instanceof ItemSignalBox && !ItemSignalBox.hasSelection(main))
				|| (off.getItem().data instanceof ItemSignalBox && !ItemSignalBox.hasSelection(off));
		if (!holdingUnselected) {
			currentTarget = null;
			return;
		}
		currentTarget = findTarget(client, player);
	}

	public static boolean trySendSelection(PlayerEntity player, Hand hand) {
		final MinecraftClient client = MinecraftClient.getInstance();
		final ClientPlayerEntity clientPlayer = client.getPlayerMapped();
		if (clientPlayer == null) {
			return false;
		}
		final Target target = findTarget(client, clientPlayer);
		currentTarget = target;
		if (target == null) {
			return false;
		}
		EmtraSignalClient.REGISTRY_CLIENT.sendPacketToServer(new PacketSelectSignalTrack(
				hand,
				target.pos1,
				target.pos2,
				target.distance,
				target.forward,
				target.pointX,
				target.pointY,
				target.pointZ
		));
		return true;
	}

	@Nullable
	public static Target findTarget(MinecraftClient client, ClientPlayerEntity player) {
		final Vector3d eye = player.getCameraPosVec(1.0F);
		final Vector3d look = player.getRotationVec(1.0F);
		final double ex = eye.getXMapped();
		final double ey = eye.getYMapped();
		final double ez = eye.getZMapped();
		final double lx = look.getXMapped();
		final double ly = look.getYMapped();
		final double lz = look.getZMapped();

		final double maxReach = MAX_RAY_REACH;

		final double reachPad = maxReach + 2.0D;
		Rail bestRail = null;
		double bestDistAlongRail = 0.0D;
		double bestScore = Double.MAX_VALUE;

		for (final MinecraftClientData.RailWrapper wrapper : MinecraftClientData.getInstance().railWrapperList.values()) {
			final Rail rail = wrapper.getRail();
			if (rail == null || rail.getTransportMode().continuousMovement) {
				continue;
			}
			// Fast AABB reject.
			if (ex + reachPad < rail.railMath.minX || ex - reachPad > rail.railMath.maxX + 1
					|| ey + reachPad < rail.railMath.minY || ey - reachPad > rail.railMath.maxY + 2
					|| ez + reachPad < rail.railMath.minZ || ez - reachPad > rail.railMath.maxZ + 1) {
				continue;
			}
			final double len = rail.railMath.getLength();
			if (len <= 0.1D) {
				continue;
			}
			final int samples = Math.max(2, (int) Math.ceil(len * 2.0D));
			for (int i = 0; i <= samples; i++) {
				final double d = len * i / samples;
				final Vector pt = rail.railMath.getPosition(d, false);
				final double score = rayScore(ex, ey, ez, lx, ly, lz, maxReach, pt.x(), pt.y() + RAIL_SURFACE_Y, pt.z());
				if (score < bestScore) {
					bestScore = score;
					bestRail = rail;
					bestDistAlongRail = d;
				}
			}
		}

		if (bestRail == null) {
			return null;
		}

		// Local refinement around the winning coarse sample.
		final double len = bestRail.railMath.getLength();
		final double refineStart = Math.max(0.0D, bestDistAlongRail - 0.5D);
		final double refineEnd = Math.min(len, bestDistAlongRail + 0.5D);
		for (double d = refineStart; d <= refineEnd + 1e-4; d += 0.08D) {
			final double clamped = Math.min(len, d);
			final Vector pt = bestRail.railMath.getPosition(clamped, false);
			final double score = rayScore(ex, ey, ez, lx, ly, lz, maxReach, pt.x(), pt.y() + RAIL_SURFACE_Y, pt.z());
			if (score < bestScore) {
				bestScore = score;
				bestDistAlongRail = clamped;
			}
		}

		// Snap to an existing boundary within MERGE_DISTANCE (effortless dual signals!), else snap to 0.5m grid.
		boolean snappedToExisting = false;
		final String railId = bestRail.getHexId();
		final List<SyncedBoundary> existing = EmtraSignalClientCache.getBoundariesOnRail(railId);
		double bestSnapDiff = EmtraSignalNetwork.MERGE_DISTANCE;
		for (final SyncedBoundary b : existing) {
			final double diff = Math.abs(b.position - bestDistAlongRail);
			if (diff <= bestSnapDiff) {
				bestSnapDiff = diff;
				bestDistAlongRail = b.position;
				snappedToExisting = true;
			}
		}
		if (!snappedToExisting) {
			bestDistAlongRail = Math.max(0.0D, Math.min(len, Math.round(bestDistAlongRail * 2.0D) / 2.0D));
		}

		final Vector p = bestRail.railMath.getPosition(bestDistAlongRail, false);
		final double dPrev = Math.max(0.0D, bestDistAlongRail - 0.25D);
		final double dNext = Math.min(len, bestDistAlongRail + 0.25D);
		final Vector pPrev = bestRail.railMath.getPosition(dPrev, false);
		final Vector pNext = bestRail.railMath.getPosition(dNext, false);
		double tx = pNext.x() - pPrev.x();
		double ty = pNext.y() - pPrev.y();
		double tz = pNext.z() - pPrev.z();
		final double tLen = Math.sqrt(tx * tx + ty * ty + tz * tz);
		if (tLen > 1e-5) {
			tx /= tLen;
			ty /= tLen;
			tz /= tLen;
		} else {
			tx = 1.0D;
			ty = 0.0D;
			tz = 0.0D;
		}

		// Arrow points in the direction the player is looking along the rail (exact Create behavior).
		final boolean forward = (lx * tx + lz * tz) >= 0.0D;
		final Position[] endpoints = EmtraSignalNetwork.getOrderedEndpoints(bestRail);
		return new Target(
				railId,
				endpoints[0],
				endpoints[1],
				bestDistAlongRail,
				forward,
				p.x(),
				p.y() + RAIL_SURFACE_Y,
				p.z(),
				tx,
				ty,
				tz,
				snappedToExisting
		);
	}

	private static double rayScore(
			double ex, double ey, double ez,
			double lx, double ly, double lz,
			double maxReach,
			double px, double py, double pz
	) {
		final double dx = px - ex;
		final double dy = py - ey;
		final double dz = pz - ez;
		final double t = dx * lx + dy * ly + dz * lz;
		if (t < 0.35D || t > maxReach) {
			return Double.MAX_VALUE;
		}
		final double rx = dx - t * lx;
		final double ry = dy - t * ly;
		final double rz = dz - t * lz;
		final double perpSq = rx * rx + ry * ry + rz * rz;
		if (perpSq > MAX_PERP_DIST * MAX_PERP_DIST) {
			return Double.MAX_VALUE;
		}
		return perpSq + 0.015D * t;
	}

	public static final class Target {
		public final String railId;
		public final Position pos1;
		public final Position pos2;
		public final double distance;
		public final boolean forward;
		public final double pointX, pointY, pointZ;
		public final double tangentX, tangentY, tangentZ;
		public final boolean snappedToExisting;

		public Target(
				String railId, Position pos1, Position pos2, double distance, boolean forward,
				double pointX, double pointY, double pointZ,
				double tangentX, double tangentY, double tangentZ,
				boolean snappedToExisting
		) {
			this.railId = railId;
			this.pos1 = pos1;
			this.pos2 = pos2;
			this.distance = distance;
			this.forward = forward;
			this.pointX = pointX;
			this.pointY = pointY;
			this.pointZ = pointZ;
			this.tangentX = tangentX;
			this.tangentY = tangentY;
			this.tangentZ = tangentZ;
			this.snappedToExisting = snappedToExisting;
		}
	}
}
