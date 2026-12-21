package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.duck.IMtrSignalLink;
import com.egehew.emtra.render.EmtraClientConfig;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import com.egehew.emtra.signal.mc.BlockSignalBox;
import com.egehew.emtra.signal.mc.EmtraSignalClientHooks.SyncedBoundary;
import com.egehew.emtra.signal.mc.EmtraSignalClientHooks.SyncedGroup;
import com.egehew.emtra.signal.mc.ItemSignalBox;
import com.egehew.emtra.signal.mc.ItemSignalLinker;
import com.egehew.emtra.signal.mc.client.EmtraSignalModelRegistry.CustomSignalModel;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.RailMath;
import org.mtr.core.data.TwoPositionsBase;
import org.mtr.core.tool.Vector;
import org.mtr.mapping.holder.BlockEntity;
import org.mtr.mapping.holder.BlockHitResult;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.Camera;
import org.mtr.mapping.holder.ClientPlayerEntity;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.CompoundTag;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.HitResult;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.LightType;
import org.mtr.mapping.holder.LightmapTextureManager;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.GraphicsHolder;
import com.egehew.emtra.render.RailRenderCache;
import com.egehew.emtra.render.RailQuadCache;
import org.mtr.mapping.render.shader.ModShaderHandler;
import org.mtr.mod.Items;
import org.mtr.mod.block.BlockSignalBase;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.render.MainRenderer;
import org.mtr.mod.render.QueuedRenderLayer;
import org.mtr.mod.render.RenderRails;
import org.mtr.mod.render.StoredMatrixTransformations;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Renders EMTRA's trackside 3D signal models and Create-style editing overlays on MTR rails:
 * <ul>
 *   <li>Always rendered: selected 3D real-world track signal models ({@link TrackSignalModelRenderer});
 *       default {@link TrackSignalModel#NONE} keeps tracks completely clean during normal gameplay.</li>
 *   <li>When holding Signal Box / Signal Linker / MTR Brush / rail tools: elevated colored signal block ribbons
 *       (high enough to clear brick/slab track covers), directional arrows, vertical beacon pins, connecting beams,
 *       live hover arrow+pin before click, and green/red placement guide after click.</li>
 *   <li>When aiming crosshair at any Signal Box: flashes THAT box's exact controlled direction arrow, pin, and beam!</li>
 * </ul>
 */
public final class EmtraSignalOverlayRenderer {

	private static final Identifier WHITE_TEXTURE = new Identifier("mtr", "textures/block/white.png");
	/** Elevated cleanly above custom 3D rail covers, brick tram slabs, and MTR node caps. */
	private static final double BLOCK_OVERLAY_Y = 0.36D;
	private static final double ARROW_Y = 0.395D;
	private static final double BOUNDARY_GAP = 0.24D;
	private static final double OVERLAY_MAX_DIST = 96.0D;
	private static final double ATO_DASH_LEN = 0.70D;
	private static final double ATO_GAP_LEN = 0.55D;
	private static final double ATO_DASH_CYCLE = ATO_DASH_LEN + ATO_GAP_LEN;

	private static long lastLinkerScanTime = 0L;
	private static long lastLinkerBoxLong = Long.MIN_VALUE;
	private static final List<BlockPos> CACHED_LINKED_LAMPS = new ArrayList<>();

	private EmtraSignalOverlayRenderer() {
	}

	public static void render() {
		if (RailRenderCache.isShadowPass()) {
			return;
		}
		final MinecraftClient client = MinecraftClient.getInstance();
		final ClientWorld world = client.getWorldMapped();
		final ClientPlayerEntity player = client.getPlayerMapped();
		if (world == null || player == null) {
			return;
		}

		final ItemStack main = player.getMainHandStack();
		final ItemStack off = player.getOffHandStack();
		final boolean holdingBox = main.getItem().data instanceof ItemSignalBox || off.getItem().data instanceof ItemSignalBox;
		final boolean holdingLinker = main.getItem().data instanceof ItemSignalLinker || off.getItem().data instanceof ItemSignalLinker;
		final boolean holdingBrush = main.getItem().equals(Items.BRUSH.get()) || off.getItem().equals(Items.BRUSH.get());
		final boolean holdingSignalTool = holdingBox || holdingLinker || holdingBrush;
		final boolean holdingRailRelated = holdingSignalTool || RenderRails.isHoldingRailRelated(player);

		final Camera camera = client.getGameRendererMapped().getCamera();
		final Vector3d camPos = camera.getPos();
		final double cx = camPos.getXMapped();
		final double cy = camPos.getYMapped();
		final double cz = camPos.getZMapped();
		final long now = System.currentTimeMillis();

		// Detect if crosshair is aimed at a Signal Box so we can flash its exact controlled direction on the rail!
		final long hoveredBoxLong = findHoveredSignalBox(client, world);
		final EmtraSignalClientCache.BoxClientState hoveredBoxState =
				hoveredBoxLong != Long.MIN_VALUE ? EmtraSignalClientCache.getBoxState(hoveredBoxLong) : null;

		// 1. Live targeting hover / active selection arrow + vertical pin + placement guide when holding Signal Box.
		if (holdingBox) {
			final ItemStack boxStack = main.getItem().data instanceof ItemSignalBox ? main : off;
			if (ItemSignalBox.hasSelection(boxStack)) {
				renderSelectedStackArrow(client, boxStack);
			} else {
				final EmtraSignalTargetingClient.Target target = EmtraSignalTargetingClient.getCurrentTarget();
				if (target != null) {
					final int color = target.snappedToExisting ? 0xFFFFD028 : 0xFF33EEFF;
					drawTrackArrow(target.pointX, target.pointY + 0.25D, target.pointZ,
							target.tangentX, target.tangentY, target.tangentZ, target.forward, color, 0.45D);
					drawVerticalPin(target.pointX, target.pointY + 0.25D, target.pointZ, color, 0.95D);
				}
			}
		}

		// 2. Linker beam highlight when holding Signal Linker.
		if (holdingLinker) {
			final ItemStack linkerStack = main.getItem().data instanceof ItemSignalLinker ? main : off;
			final BlockPos selectedBox = ItemSignalLinker.getSelectedBox(linkerStack);
			if (selectedBox != null) {
				renderLinkerLines(world, selectedBox, cx, cy, cz);
			}
		}

		if (!EmtraSignalClientCache.isActive()) {
			return;
		}

		// 3. Elevated Create-style colored signal blocks along rails (when holding Signal Box / Linker / Brush / rail tools).
		if (holdingRailRelated && EmtraClientConfig.SIGNAL_BLOCK_OVERLAY) {
			renderSignalBlockRibbons(cx, cy, cz);
		}

		// 4. Real-world 3D track models (always visible if chosen; NONE by default!) + editing overlays + hovered box direction flash!
		renderBoundaryModelsAndMarkers(world, cx, cy, cz, now, holdingRailRelated, hoveredBoxLong, hoveredBoxState);
	}

	private static long findHoveredSignalBox(MinecraftClient client, ClientWorld world) {
		final HitResult hit = client.getCrosshairTargetMapped();
		if (hit == null || !BlockHitResult.isInstance(hit)) {
			return Long.MIN_VALUE;
		}
		final BlockPos pos = BlockHitResult.cast(hit).getBlockPos();
		if (pos == null) {
			return Long.MIN_VALUE;
		}
		if (world.getBlockState(pos).getBlock().data instanceof BlockSignalBox) {
			return pos.asLong();
		}
		return Long.MIN_VALUE;
	}

	private static void renderSelectedStackArrow(MinecraftClient client, ItemStack stack) {
		final CompoundTag tag = stack.getTag();
		if (tag == null) {
			return;
		}
		final double px = tag.getDouble(ItemSignalBox.KEY_POINT_X);
		final double py = tag.getDouble(ItemSignalBox.KEY_POINT_Y);
		final double pz = tag.getDouble(ItemSignalBox.KEY_POINT_Z);
		final boolean forward = tag.getBoolean(ItemSignalBox.KEY_SELECTED_FORWARD);
		final double dist = tag.getDouble(ItemSignalBox.KEY_SELECTED_DIST);
		final Position p1 = new Position(tag.getLong(ItemSignalBox.KEY_X1), tag.getLong(ItemSignalBox.KEY_Y1), tag.getLong(ItemSignalBox.KEY_Z1));
		final Position p2 = new Position(tag.getLong(ItemSignalBox.KEY_X2), tag.getLong(ItemSignalBox.KEY_Y2), tag.getLong(ItemSignalBox.KEY_Z2));

		double tx, ty = 0.0D, tz;
		final Rail rail = findClientRail(TwoPositionsBase.getHexId(p1, p2));
		if (rail != null) {
			final double len = rail.railMath.getLength();
			final double clamped = Math.max(0.0D, Math.min(len, dist));
			final Vector a = rail.railMath.getPosition(Math.max(0.0D, clamped - 0.25D), false);
			final Vector b = rail.railMath.getPosition(Math.min(len, clamped + 0.25D), false);
			tx = b.x() - a.x();
			ty = b.y() - a.y();
			tz = b.z() - a.z();
		} else {
			tx = p2.getX() - p1.getX();
			tz = p2.getZ() - p1.getZ();
		}
		final double tLen = Math.sqrt(tx * tx + ty * ty + tz * tz);
		if (tLen > 1e-4) {
			tx /= tLen;
			ty /= tLen;
			tz /= tLen;
		} else {
			tx = 1.0D;
			ty = 0.0D;
			tz = 0.0D;
		}

		// Pulsing green arrow + tall vertical beacon pin right on the selected rail point!
		drawTrackArrow(px, py + 0.26D, pz, tx, ty, tz, forward, 0xFF28FF60, 0.48D);
		drawVerticalPin(px, py + 0.26D, pz, 0xFF28FF60, 1.35D);

		// Live guide line from selected rail spot to player's crosshair block (green if in range, red if > 24 blocks).
		final HitResult hit = client.getCrosshairTargetMapped();
		if (hit != null) {
			final Vector3d hp = hit.getPos();
			final double hx = hp.getXMapped();
			final double hy = hp.getYMapped();
			final double hz = hp.getZMapped();
			final double dx = hx - px;
			final double dy = hy - py;
			final double dz = hz - pz;
			final double distSq = dx * dx + dy * dy + dz * dz;
			if (distSq > 0.25D && distSq < 1600.0D) {
				final int lineColor = distSq <= ItemSignalBox.MAX_PLACEMENT_DISTANCE * ItemSignalBox.MAX_PLACEMENT_DISTANCE
						? 0xFF28FF60
						: 0xFFFF3030;
				MainRenderer.scheduleRender(QueuedRenderLayer.LINES, (gh, offset) -> gh.drawLineInWorld(
						(float) (px - offset.getXMapped()), (float) (py + 0.42D - offset.getYMapped()), (float) (pz - offset.getZMapped()),
						(float) (hx - offset.getXMapped()), (float) (hy + 0.1D - offset.getYMapped()), (float) (hz - offset.getZMapped()),
						lineColor
				));
			}
		}
	}

	@Nullable
	private static Rail findClientRail(String railId) {
		final MinecraftClientData data = MinecraftClientData.getInstance();
		final Rail direct = data.railIdMap.get(railId);
		if (direct != null) {
			return direct;
		}
		final MinecraftClientData.RailWrapper wrapper = data.railWrapperList.get(railId);
		return wrapper != null ? wrapper.getRail() : null;
	}

	private static void renderSignalBlockRibbons(double cx, double cy, double cz) {
		for (final MinecraftClientData.RailWrapper wrapper : MinecraftClientData.getInstance().railWrapperList.values()) {
			if (!wrapper.shouldRender) {
				continue;
			}
			final Rail rail = wrapper.getRail();
			if (rail == null || rail.getTransportMode().continuousMovement) {
				continue;
			}
			if (cx + OVERLAY_MAX_DIST < rail.railMath.minX || cx - OVERLAY_MAX_DIST > rail.railMath.maxX + 1
					|| cy + OVERLAY_MAX_DIST < rail.railMath.minY || cy - OVERLAY_MAX_DIST > rail.railMath.maxY + 2
					|| cz + OVERLAY_MAX_DIST < rail.railMath.minZ || cz - OVERLAY_MAX_DIST > rail.railMath.maxZ + 1) {
				continue;
			}
			final String railId = rail.getHexId();
			final double len = rail.railMath.getLength();
			if (len <= 0.05D) {
				continue;
			}

			final List<SyncedBoundary> boundaries = EmtraSignalClientCache.getBoundariesOnRail(railId);
			if (boundaries.isEmpty()) {
				final SyncedGroup group = EmtraSignalClientCache.getSingleGroupForRail(railId);
				if (group != null) {
					drawRailRibbon(rail, 0.0D, len, group);
				}
			} else {
				drawRailRibbon(rail, 0.0D, Math.max(0.0D, boundaries.get(0).position - BOUNDARY_GAP),
						EmtraSignalClientCache.getGroup(boundaries.get(0).groupBackward));
				for (int i = 0; i < boundaries.size() - 1; i++) {
					final double s = boundaries.get(i).position + BOUNDARY_GAP;
					final double e = boundaries.get(i + 1).position - BOUNDARY_GAP;
					if (e > s) {
						drawRailRibbon(rail, s, e, EmtraSignalClientCache.getGroup(boundaries.get(i).groupForward));
					}
				}
				final SyncedBoundary last = boundaries.get(boundaries.size() - 1);
				final double s = last.position + BOUNDARY_GAP;
				if (len > s) {
					drawRailRibbon(rail, s, len, EmtraSignalClientCache.getGroup(last.groupForward));
				}
			}
		}
	}

	private static void drawRailRibbon(Rail rail, double startDist, double endDist, @Nullable SyncedGroup group) {
		if (group == null || endDist - startDist <= 0.05D) {
			return;
		}
		final int baseRgb = EmtraSignalClientCache.getGroupRgb(group);
		// Only flash when physically occupied by a train so approaching trains never make the next block flicker prematurely!
		final int argb = group.occupied
				? MainRenderer.getFlashingColor(baseRgb, 1)
				: (0xFF000000 | baseRgb);

		final double span = endDist - startDist;
		final double halfWidth = 0.16D;

		final boolean dashed = group.atoZone;
		final RibbonSpan key = new RibbonSpan(rail.railMath, startDist, endDist, halfWidth, dashed);
		final List<double[]> quads = RIBBONS.computeIfAbsent(key, ignored -> dashed
				? buildDashes(rail, startDist, endDist, span, halfWidth)
				: buildSolidRibbon(rail, startDist, span, halfWidth));
		if (quads.isEmpty()) {
			return;
		}
		RailQuadCache.ribbon(rail, startDist, endDist, dashed, WHITE_TEXTURE, (gh, offset) -> {
			final double cx = offset.getXMapped(), cy = offset.getYMapped(), cz = offset.getZMapped();
			final int light = GraphicsHolder.getDefaultLight();
			for (int i = 0, n = quads.size(); i < n; i++) {
				final double[] q = quads.get(i);
				// Long rails can extend well past the overlay range. Keep the original ATO distance cutoff.
				if (dashed && (Math.abs(q[0] - cx) > OVERLAY_MAX_DIST + 1 || Math.abs(q[1] - cy) > OVERLAY_MAX_DIST + 1
						|| Math.abs(q[2] - cz) > OVERLAY_MAX_DIST + 1)) {
					continue;
				}
				// Convert to camera-relative floats once for both windings.
				final float x1 = (float) (q[0] - cx), y1 = (float) (q[1] - cy), z1 = (float) (q[2] - cz);
				final float x2 = (float) (q[3] - cx), z2 = (float) (q[4] - cz);
				final float x3 = (float) (q[5] - cx), y2 = (float) (q[6] - cy), z3 = (float) (q[7] - cz);
				final float x4 = (float) (q[8] - cx), z4 = (float) (q[9] - cz);
				IDrawing.drawTexture(gh, x1, y1, z1, x2, y1, z2, x3, y2, z3, x4, y2, z4,
						0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, light);
				IDrawing.drawTexture(gh, x2, y1, z2, x1, y1, z1, x4, y2, z4, x3, y2, z3,
						0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, light);
			}
		});
	}

	// Geometry only. The aspect and flashing colour still come from the live group every frame.
	private record RibbonSpan(RailMath curve, double start, double end, double halfWidth, boolean dashed) {}
	private static final Map<RibbonSpan, List<double[]>> RIBBONS = new LinkedHashMap<>(128, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<RibbonSpan, List<double[]>> eldest) {
			return size() > 256;
		}
	};

	private static List<double[]> buildSolidRibbon(Rail rail, double startDist, double span, double halfWidth) {
		final int steps = Math.max(1, (int) Math.ceil(span / 1.5D));

		final double[] xs = new double[steps + 1];
		final double[] ys = new double[steps + 1];
		final double[] zs = new double[steps + 1];
		final double[] rxs = new double[steps + 1];
		final double[] rzs = new double[steps + 1];

		for (int i = 0; i <= steps; i++) {
			final double d = startDist + span * i / steps;
			final Vector p = rail.railMath.getPosition(d, false);
			xs[i] = p.x();
			ys[i] = p.y() + BLOCK_OVERLAY_Y;
			zs[i] = p.z();
		}
		for (int i = 0; i <= steps; i++) {
			final int iPrev = Math.max(0, i - 1);
			final int iNext = Math.min(steps, i + 1);
			double dx = xs[iNext] - xs[iPrev];
			double dz = zs[iNext] - zs[iPrev];
			final double l = Math.sqrt(dx * dx + dz * dz);
			if (l > 1e-5) {
				rxs[i] = (-dz / l) * halfWidth;
				rzs[i] = (dx / l) * halfWidth;
			} else {
				rxs[i] = halfWidth;
				rzs[i] = 0.0D;
			}
		}

		final List<double[]> quads = new ArrayList<>(steps);
		for (int i = 0; i < steps; i++) {
			quads.add(new double[]{
					xs[i] - rxs[i], ys[i], zs[i] - rzs[i],
					xs[i] + rxs[i], zs[i] + rzs[i],
					xs[i+1] + rxs[i+1], ys[i+1], zs[i+1] + rzs[i+1],
					xs[i+1] - rxs[i+1], zs[i+1] - rzs[i+1]
			});
		}
		return quads;
	}

	private static List<double[]> buildDashes(Rail rail, double startDist, double endDist, double span, double halfWidth) {
		final List<double[]> dashes = new ArrayList<>();
		if (span <= ATO_DASH_LEN) {
			appendDashQuad(rail, startDist, endDist, halfWidth, dashes);
		} else {
			final double firstPhase = Math.floor(startDist / ATO_DASH_CYCLE) * ATO_DASH_CYCLE;
			for (double d = firstPhase; d < endDist; d += ATO_DASH_CYCLE) {
				final double s = Math.max(startDist, d);
				final double e = Math.min(endDist, d + ATO_DASH_LEN);
				if (e - s >= 0.14D) {
					appendDashQuad(rail, s, e, halfWidth, dashes);
				}
			}
			if (dashes.isEmpty()) {
				appendDashQuad(rail, startDist, endDist, halfWidth, dashes);
			}
		}
		return dashes;
	}

	private static void appendDashQuad(Rail rail, double s, double e, double halfWidth, List<double[]> out) {
		final Vector p1 = rail.railMath.getPosition(s, false);
		final Vector p2 = rail.railMath.getPosition(e, false);
		final double dx = p2.x() - p1.x();
		final double dz = p2.z() - p1.z();
		final double l = Math.sqrt(dx * dx + dz * dz);
		final double rx;
		final double rz;
		if (l > 1e-5D) {
			rx = (-dz / l) * halfWidth;
			rz = (dx / l) * halfWidth;
		} else {
			rx = halfWidth;
			rz = 0.0D;
		}
		final double y1 = p1.y() + BLOCK_OVERLAY_Y;
		final double y2 = p2.y() + BLOCK_OVERLAY_Y;
		out.add(new double[]{
				p1.x() - rx, y1, p1.z() - rz,
				p1.x() + rx, p1.z() + rz,
				p2.x() + rx, y2, p2.z() + rz,
				p2.x() - rx, p2.z() - rz
		});
	}

	private static void renderBoundaryModelsAndMarkers(
			ClientWorld world,
			double cx, double cy, double cz,
			long now,
			boolean holdingRailRelated,
			long hoveredBoxLong,
			@Nullable EmtraSignalClientCache.BoxClientState hoveredBoxState
	) {
		final UUID hoveredBoundaryId = hoveredBoxState != null ? hoveredBoxState.boundaryId : null;
		final boolean flashBright = ((now / 170L) & 1L) == 0L;

		for (final SyncedBoundary b : EmtraSignalClientCache.getAllBoundaries()) {
			final boolean hasCustomModel = (b.hasForward && !b.modelIdForward.isEmpty())
					|| (b.hasBackward && !b.modelIdBackward.isEmpty());
			final boolean isHoveredBoundary = hoveredBoundaryId != null && hoveredBoundaryId.equals(b.id);
			if (!holdingRailRelated && !isHoveredBoundary && !hasCustomModel) {
				continue;
			}
			final Rail rail = findClientRail(b.railId);
			if (rail == null) {
				continue;
			}
			final double len = rail.railMath.getLength();
			final double clamped = Math.max(0.0D, Math.min(len, b.position));
			final Vector p = rail.railMath.getPosition(clamped, false);
			final double dx = p.x() - cx;
			final double dy = p.y() - cy;
			final double dz = p.z() - cz;
			if (dx * dx + dy * dy + dz * dz > OVERLAY_MAX_DIST * OVERLAY_MAX_DIST) {
				continue;
			}

			final Vector pPrev = rail.railMath.getPosition(Math.max(0.0D, clamped - 0.25D), false);
			final Vector pNext = rail.railMath.getPosition(Math.min(len, clamped + 0.25D), false);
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

			final double px = p.x();
			final double baseY = p.y();
			final double arrowY = baseY + ARROW_Y;
			final double pz = p.z();

			// 1. Always render selected community resource-pack track signal models (None/empty = clean rail by default!).
			if (b.hasForward && !b.modelIdForward.isEmpty()) {
				renderCustomPackModel(world, b.modelIdForward, b.stateForward, px, baseY, pz, tx, ty, tz, true);
			}
			if (b.hasBackward && !b.modelIdBackward.isEmpty()) {
				renderCustomPackModel(world, b.modelIdBackward, b.stateBackward, px, baseY, pz, tx, ty, tz, false);
			}

			final boolean hoveredForward = isHoveredBoundary && hoveredBoxState.forward;
			final boolean hoveredBackward = isHoveredBoundary && !hoveredBoxState.forward;

			// 2. Render directional track arrows when holding rail/signal/brush tools OR aiming at a Signal Box!
			final boolean drawForwardArrow = b.hasForward && (holdingRailRelated || hoveredForward);
			final boolean drawBackwardArrow = b.hasBackward && (holdingRailRelated || hoveredBackward);

			int pinColor = 0xFFFFFFFF;
			if (drawForwardArrow) {
				final int stateColor = resolveSignalArgb(b.typeForward, b.stateForward, now);
				pinColor = stateColor;
				final int arrowColor = hoveredForward ? (flashBright ? 0xFFFFFFFF : 0xFF33F0FF) : stateColor;
				final double arrowSize = hoveredForward ? (flashBright ? 0.56D : 0.44D) : (holdingRailRelated ? 0.42D : 0.34D);
				drawTrackArrow(px, arrowY, pz, tx, ty, tz, true, arrowColor, arrowSize);
			}
			if (drawBackwardArrow) {
				final int stateColor = resolveSignalArgb(b.typeBackward, b.stateBackward, now);
				if (!drawForwardArrow) {
					pinColor = stateColor;
				}
				final int arrowColor = hoveredBackward ? (flashBright ? 0xFFFFFFFF : 0xFF33F0FF) : stateColor;
				final double arrowSize = hoveredBackward ? (flashBright ? 0.56D : 0.44D) : (holdingRailRelated ? 0.42D : 0.34D);
				drawTrackArrow(px, arrowY, pz, tx, ty, tz, false, arrowColor, arrowSize);
			}

			// 3. Draw vertical beacon pins + connecting beams when holding Signal Box / Linker / Brush / rail tools,
			//    or flash the exact beam+pin for whichever Signal Box the player is aiming at!
			if (holdingRailRelated || isHoveredBoundary) {
				final int effectivePinColor = isHoveredBoundary
						? (flashBright ? 0xFFFFFFFF : 0xFF33F0FF)
						: pinColor;
				drawVerticalPin(px, arrowY, pz, effectivePinColor, isHoveredBoundary ? 1.40D : 1.15D);

				final int fColor = resolveSignalArgb(b.typeForward, b.stateForward, now);
				for (final long boxLong : b.forwardBoxPositions) {
					final boolean isThisHovered = boxLong == hoveredBoxLong;
					if (holdingRailRelated || isThisHovered) {
						final int lineColor = isThisHovered ? (flashBright ? 0xFFFFFFFF : 0xFF33F0FF) : fColor;
						drawLineToBox(world, boxLong, px, arrowY + 0.12D, pz, lineColor);
					}
				}
				final int bColor = resolveSignalArgb(b.typeBackward, b.stateBackward, now);
				for (final long boxLong : b.backwardBoxPositions) {
					final boolean isThisHovered = boxLong == hoveredBoxLong;
					if (holdingRailRelated || isThisHovered) {
						final int lineColor = isThisHovered ? (flashBright ? 0xFFFFFFFF : 0xFF33F0FF) : bColor;
						drawLineToBox(world, boxLong, px, arrowY + 0.12D, pz, lineColor);
					}
				}
			}
		}
	}

	private static int resolveSignalArgb(SignalType type, SignalState state, long now) {
		return (type == SignalType.ATO_SIGNAL && state == SignalState.GREEN)
				? 0xFF00D4FF
				: state.toArgb(now);
	}

	private static void renderCustomPackModel(
			ClientWorld world,
			String modelId,
			SignalState state,
			double px, double py, double pz,
			double tx, double ty, double tz,
			boolean forward
	) {
		final CustomSignalModel model = EmtraSignalModelRegistry.getModel(modelId);
		if (model == null) {
			return;
		}
		final double fx = forward ? tx : -tx;
		final double fy = forward ? ty : -ty;
		final double fz = forward ? tz : -tz;
		final double horiz = Math.hypot(fx, fz);
		final float yawRad = (float) Math.atan2(fx, fz);
		final float pitchRad = horiz > 1.0E-4D ? (float) -Math.atan2(fy, horiz) : 0.0F;

		final BlockPos lightPos = new BlockPos((int) Math.floor(px), (int) Math.floor(py + 0.5D), (int) Math.floor(pz));
		final int worldLight = LightmapTextureManager.pack(
				world.getLightLevel(LightType.getBlockMapped(), lightPos),
				world.getLightLevel(LightType.getSkyMapped(), lightPos)
		);

		final StoredMatrixTransformations base = new StoredMatrixTransformations(px, py, pz);
		base.add(gh -> {
			gh.rotateYRadians(yawRad);
			if (Math.abs(pitchRad) > 1.0E-4F) {
				gh.rotateXRadians(pitchRad);
			}
		});
		model.render(base, state, worldLight);
	}

	/** Draws a crisp glowing vertical beacon post directly on a rail signal point. */
	private static void drawVerticalPin(double px, double py, double pz, int argb, double height) {
		final double halfW = 0.045D;
		final double topY = py + height;
		MainRenderer.scheduleRender(WHITE_TEXTURE, false, QueuedRenderLayer.LIGHT, (gh, offset) -> {
			IDrawing.drawTexture(gh,
					px - halfW, topY, pz, px + halfW, topY, pz, px + halfW, py, pz, px - halfW, py, pz,
					offset, 0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, GraphicsHolder.getDefaultLight());
			IDrawing.drawTexture(gh,
					px + halfW, topY, pz, px - halfW, topY, pz, px - halfW, py, pz, px + halfW, py, pz,
					offset, 0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, GraphicsHolder.getDefaultLight());
			IDrawing.drawTexture(gh,
					px, topY, pz - halfW, px, topY, pz + halfW, px, py, pz + halfW, px, py, pz - halfW,
					offset, 0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, GraphicsHolder.getDefaultLight());
			IDrawing.drawTexture(gh,
					px, topY, pz + halfW, px, topY, pz - halfW, px, py, pz - halfW, px, py, pz + halfW,
					offset, 0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, GraphicsHolder.getDefaultLight());
		});
	}

	private static void drawLineToBox(ClientWorld world, long boxLong, double px, double py, double pz, int argb) {
		final BlockPos boxPos = BlockPos.fromLong(boxLong);
		// Client-side Axiom/WorldEdit guard: never draw beams to deleted/replaced ghost positions.
		if (!(world.getBlockState(boxPos).getBlock().data instanceof BlockSignalBox)) {
			return;
		}
		final double bx = boxPos.getX() + 0.5D;
		final double by = boxPos.getY() + 0.5D;
		final double bz = boxPos.getZ() + 0.5D;
		MainRenderer.scheduleRender(QueuedRenderLayer.LINES, (gh, offset) -> gh.drawLineInWorld(
				(float) (bx - offset.getXMapped()), (float) (by - offset.getYMapped()), (float) (bz - offset.getZMapped()),
				(float) (px - offset.getXMapped()), (float) (py - offset.getYMapped()), (float) (pz - offset.getZMapped()),
				argb
		));
	}

	private static void renderLinkerLines(ClientWorld world, BlockPos boxPos, double cx, double cy, double cz) {
		final double bx = boxPos.getX() + 0.5D;
		final double by = boxPos.getY() + 0.6D;
		final double bz = boxPos.getZ() + 0.5D;
		final long boxLong = boxPos.asLong();

		MainRenderer.scheduleRender(QueuedRenderLayer.LINES, (gh, offset) -> gh.drawLineInWorld(
				(float) (bx - offset.getXMapped()), (float) (boxPos.getY() - offset.getYMapped()), (float) (bz - offset.getZMapped()),
				(float) (bx - offset.getXMapped()), (float) (boxPos.getY() + 2.0D - offset.getYMapped()), (float) (bz - offset.getZMapped()),
				0xFF33EEFF
		));

		final long now = System.currentTimeMillis();
		if (boxLong != lastLinkerBoxLong || now - lastLinkerScanTime > 300L) {
			lastLinkerBoxLong = boxLong;
			lastLinkerScanTime = now;
			CACHED_LINKED_LAMPS.clear();
			if (Math.abs(cx - boxPos.getX()) <= 64.0D && Math.abs(cz - boxPos.getZ()) <= 64.0D) {
				final int radius = 16;
				for (int dx = -radius; dx <= radius; dx++) {
					for (int dz = -radius; dz <= radius; dz++) {
						if (dx * dx + dz * dz > radius * radius) {
							continue;
						}
						for (int dy = -6; dy <= 10; dy++) {
							final BlockPos check = new BlockPos(boxPos.getX() + dx, boxPos.getY() + dy, boxPos.getZ() + dz);
							if (!(world.getBlockState(check).getBlock().data instanceof BlockSignalBase)) {
								continue;
							}
							final BlockEntity rawBe = world.getBlockEntity(check);
							if (rawBe != null && rawBe.data instanceof IMtrSignalLink) {
								final IMtrSignalLink link = (IMtrSignalLink) rawBe.data;
								if (link.emtra$getLinkedSignalBox(false) == boxLong || link.emtra$getLinkedSignalBox(true) == boxLong) {
									CACHED_LINKED_LAMPS.add(check);
								}
							}
						}
					}
				}
			}
		}

		for (final BlockPos check : CACHED_LINKED_LAMPS) {
			final double lx = check.getX() + 0.5D;
			final double ly = check.getY() + 0.5D;
			final double lz = check.getZ() + 0.5D;
			MainRenderer.scheduleRender(QueuedRenderLayer.LINES, (gh, offset) -> gh.drawLineInWorld(
					(float) (bx - offset.getXMapped()), (float) (by - offset.getYMapped()), (float) (bz - offset.getZMapped()),
					(float) (lx - offset.getXMapped()), (float) (ly - offset.getYMapped()), (float) (lz - offset.getZMapped()),
					0xFF40FFAA
			));
		}
	}

	/** Draws a crisp Create-style transverse sleeper bar + directional chevron pointing along {@code (forward ? +T : -T)}. */
	private static void drawTrackArrow(
			double px, double py, double pz,
			double tx, double ty, double tz,
			boolean forward,
			int argb,
			double size
	) {
		final double fx = forward ? tx : -tx;
		final double fy = forward ? ty : -ty;
		final double fz = forward ? tz : -tz;
		double rx = -fz;
		double rz = fx;
		final double rLen = Math.sqrt(rx * rx + rz * rz);
		if (rLen > 1e-5) {
			rx /= rLen;
			rz /= rLen;
		} else {
			rx = 1.0D;
			rz = 0.0D;
		}

		final double barHalfW = 0.68D;
		final double barHalfT = 0.09D;
		final double tipOffset = size * 1.5D;
		final double wingOffset = size * 0.45D;
		final double wingW = size * 0.88D;

		final double finalRx = rx;
		final double finalRz = rz;
		MainRenderer.scheduleRender(WHITE_TEXTURE, false, QueuedRenderLayer.LIGHT, (gh, offset) -> {
			final double bx1 = px - finalRx * barHalfW - fx * barHalfT;
			final double bz1 = pz - finalRz * barHalfW - fz * barHalfT;
			final double bx2 = px + finalRx * barHalfW - fx * barHalfT;
			final double bz2 = pz + finalRz * barHalfW - fz * barHalfT;
			final double bx3 = px + finalRx * barHalfW + fx * barHalfT;
			final double bz3 = pz + finalRz * barHalfW + fz * barHalfT;
			final double bx4 = px - finalRx * barHalfW + fx * barHalfT;
			final double bz4 = pz - finalRz * barHalfW + fz * barHalfT;
			IDrawing.drawTexture(gh,
					bx1, py, bz1, bx2, py, bz2, bx3, py, bz3, bx4, py, bz4,
					offset, 0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, GraphicsHolder.getDefaultLight());
			IDrawing.drawTexture(gh,
					bx2, py, bz2, bx1, py, bz1, bx4, py, bz4, bx3, py, bz3,
					offset, 0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, GraphicsHolder.getDefaultLight());

			final double tipX = px + fx * tipOffset;
			final double tipY = py + fy * tipOffset;
			final double tipZ = pz + fz * tipOffset;
			final double leftX = px + fx * wingOffset - finalRx * wingW;
			final double leftY = py + fy * wingOffset;
			final double leftZ = pz + fz * wingOffset - finalRz * wingW;
			final double rightX = px + fx * wingOffset + finalRx * wingW;
			final double rightY = py + fy * wingOffset;
			final double rightZ = pz + fz * wingOffset + finalRz * wingW;
			IDrawing.drawTexture(gh,
					leftX, leftY, leftZ, rightX, rightY, rightZ, tipX, tipY, tipZ, tipX, tipY, tipZ,
					offset, 0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, GraphicsHolder.getDefaultLight());
			IDrawing.drawTexture(gh,
					rightX, rightY, rightZ, leftX, leftY, leftZ, tipX, tipY, tipZ, tipX, tipY, tipZ,
					offset, 0.0F, 0.0F, 1.0F, 1.0F, Direction.UP, argb, GraphicsHolder.getDefaultLight());
		});
	}
}
