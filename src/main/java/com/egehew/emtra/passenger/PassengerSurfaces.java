package com.egehew.emtra.passenger;

import com.egehew.emtra.EmtraMod;
import com.egehew.emtra.passenger.PassengerTextures.MapFormat;
import com.egehew.emtra.render.RailRenderCache;
import org.mtr.core.tool.Vector;
import com.egehew.emtra.passenger.SurfaceLayout.*;
import com.egehew.emtra.render.mixin.PartPositionAccessor;
import org.mtr.libraries.com.google.gson.*;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.mapper.ResourceManagerHelper;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.mod.render.MainRenderer;
import org.mtr.mod.render.QueuedRenderLayer;
import org.mtr.mod.render.StoredMatrixTransformations;
import org.mtr.mod.resource.PartPosition;

import java.awt.Paint;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class PassengerSurfaces {
	private static final SurfaceLayout LAYOUT=new SurfaceLayout();
	private record Image(Identifier texture,int width,int height) {}
	private static final Map<String,Image> POSTERS=new HashMap<>();
	private static final Map<String,Identifier> IDENTIFIERS=new HashMap<>();

	public static List<Slot> slots(List<String> cars) { return LAYOUT.slots(cars); }

	public static List<Slot> screens(List<String> cars) { return LAYOUT.slots(cars,"PINFO"); }

	public static Identifier asset(String id) { return IDENTIFIERS.get(id); }

	private static final Map<String,Double> RATIOS=new HashMap<>();
	public static double assetRatio(String id) { return RATIOS.getOrDefault(id,1.0); }

	public record PosterTile(Identifier texture,UV bounds,UV source) {}

	private static List<PosterTile> tiles(Image image,Identifier atlas,UV original,int width,int height,PassengerSettings.Sizing sizing) {
		var pieces=SurfaceLayout.posterLayout(image==null ? 0 : image.width,image==null ? 0 : image.height,
				width,height,original,sizing);
		List<PosterTile> result=new ArrayList<>(pieces.size());
		for (Piece piece:pieces) {
			result.add(new PosterTile(piece.background() ? atlas : image.texture,piece.bounds(),piece.source()));
		}
		return result;
	}

	public static List<PosterTile> preview(Slot slot,String name,PassengerSettings.Sizing sizing) {
		return tiles(POSTERS.get(name),new Identifier(slot.atlas()),slot.original(),slot.width(),slot.height(),sizing);
	}

	private static int[] dimensions(InputStream stream,boolean gif) {
		try {
			var input=new DataInputStream(stream);
			long header=input.readLong();
			if (gif) { // GIF logical screen dimensions are little endian.
				if (header>>>40!=0x474946L) return new int[2];
				return new int[]{Short.toUnsignedInt(Short.reverseBytes((short)header)),
						input.readUnsignedByte() | input.readUnsignedByte()<<8};
			}
			if (header!=0x89504e470d0a1a0aL) return new int[2];
			input.skipNBytes(8);
			return new int[]{input.readInt(),input.readInt()};
		} catch (IOException ignored) { return new int[2]; }
	}
	private static final Map<Key,Panel> PARTS = new HashMap<>();
	private static final Map<String,List<Panel>> VEHICLES = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private static final Map<String,Map<String,JsonObject>> CABINS=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	public static Identifier cabin(Slot screen) {
		if (screen==null) return null;
		JsonObject manifest=CABINS.getOrDefault(screen.vehicle(),Map.of()).get(screen.face());
		return manifest==null ? null : PassengerTextures.cabin(manifest,screen);
	}

	private static final Map<String,MultimediaScript> SCRIPTS=new HashMap<>();
	public static MultimediaScript script(String id) { return SCRIPTS.get(id); }

	private static final Map<String,Map<String,List<String>>> PACKS=new HashMap<>();
	public static Map<String,List<String>> packs(String folder) {
		return Collections.unmodifiableMap(PACKS.getOrDefault(folder,Map.of()));
	}

	// MTR exposes the winning asset but not its pack ID. Use the same active resource manager
	// so a higher-priority replacement is listed only once, under its actual owner.
	private static String resourcePack(Identifier id) {
		try {
			Object manager=MinecraftClient.getInstance().getResourceManager().data;
			for (String method:List.of("getResource","method_14486","m_213713_")) {
				try {
					var get=manager.getClass().getMethod(method,id.data.getClass());
					var resource=((Optional<?>)get.invoke(manager,id.data)).orElseThrow();
					for (String name:List.of("sourcePackId","getResourcePackName","method_14480","m_215506_")) {
						try { return (String)resource.getClass().getMethod(name).invoke(resource); }
						catch (NoSuchMethodException ignored) {}
					}
					break;
				} catch (NoSuchMethodException ignored) {}
			}
		} catch (ReflectiveOperationException | RuntimeException ignored) {}
		return id.getNamespace();
	}

	private static final SortedSet<String> ASSETS = new TreeSet<>();

	public static boolean hasAsset(String id,String folder) {
		return ASSETS.contains(id) && id.contains(":"+folder+"/");
	}

	public static List<String> assets(String folder) {
		return ASSETS.stream().filter(id -> id.contains(":"+folder+"/")).toList();
	}

	public static void reload() {
		LAYOUT.parts.clear();
		LAYOUT.vehicles.clear();
		IDENTIFIERS.clear();
		POSTERS.clear();
		RATIOS.clear();
		PARTS.clear();
		VEHICLES.clear();
		ASSETS.clear();
		PACKS.clear();
		MultimediaScript.reloadSandbox();
		SCRIPTS.clear();
		CABINS.clear();
		DISPLAYS.clear();
		PassengerTextures.clear();
		PassengerTextures.loadPaper();
		ResourceManagerHelper.readResource(new Identifier("mtr","font/noto-sans-semibold.ttf"),RouteDiagram::loadFont);
		Map<String,JsonObject> manifests=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		ResourceManagerHelper.readDirectory("emtra", (id,in) -> {
			if (!id.getPath().endsWith("_surfaces.json")) return;
			try {
				load(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject(),manifests);
			} catch (RuntimeException e) {
				EmtraMod.LOGGER.warn("Invalid EMTRA vehicle surfaces {}",id.getPath(),e);
			}
		});
		if (manifests.values().stream().anyMatch(CabinPreview::needsBody)) {
			ResourceManagerHelper.readAllResources(new Identifier("mtr","mtr_custom_resources.json"),in->{
				try {
					CabinPreview.findBodies(JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject(),manifests);
				} catch (RuntimeException ex) { EmtraMod.LOGGER.warn("Cannot resolve EMTRA cabin models",ex); }
			});
		}
		manifests.values().removeIf(root->!root.has("model") || !root.get("model").isJsonPrimitive()
				|| !root.get("model").getAsString().matches(".*[.](bbmodel|obj)"));
		manifests.forEach((id,manifest)->CABINS.put(id,CabinPreview.batches(manifest)));
		EmtraMod.LOGGER.info("Passenger displays loaded for {} vehicle IDs",VEHICLES.size());
		for (String path:List.of(MultimediaScript.FOLDER,MultimediaScript.ROUTES)) ResourceManagerHelper.readDirectory(path,(id,in)->{
			String name=id.getNamespace()+":"+id.getPath();
			if (!MultimediaScript.validId(name) && !MultimediaScript.routeId(name)) return;
			try {
				var script=new MultimediaScript(name,in);
				SCRIPTS.put(name,script);
				ASSETS.add(name);
				if (script.error()!=null) EmtraMod.LOGGER.warn("Sandbox rejected {}: {}",name,script.error());
			} catch (IOException ex) { EmtraMod.LOGGER.warn("Cannot load multimedia script {}",name,ex); }
		});
		for (String folder : List.of("multimedia/media","multimedia/wallpapers","posters","route_maps/custom")) {
			ResourceManagerHelper.readDirectory(folder,(id,in) -> {
				if (id.getPath().endsWith(folder.equals("multimedia/media") ? ".gif" : ".png")) {
					String name=id.getNamespace()+":"+id.getPath();
					int[] size=dimensions(in,folder.equals("multimedia/media"));
					if (size[0]<=0 || size[1]<=0) return;
					RATIOS.put(name,(double)size[0]/size[1]);
					if (folder.equals("posters")) POSTERS.put(name,new Image(id,size[0],size[1]));
					ASSETS.add(name);
					IDENTIFIERS.put(name,id);
					PACKS.computeIfAbsent(folder,k->new TreeMap<>()).computeIfAbsent(resourcePack(id),k->new ArrayList<>()).add(name);
				}
			});
		}
		PACKS.values().forEach(packs->packs.replaceAll((pack,items)->items.stream().sorted().toList()));
	}

	private static void load(JsonObject root,Map<String,JsonObject> manifests) {
		Identifier atlas=new Identifier(root.get("texture").getAsString());
		int[][] size={new int[2]};
		Map<String,Paint> papers=new HashMap<>();
		ResourceManagerHelper.readResource(atlas,in->{
			var stream=new BufferedInputStream(in);
			stream.mark(24);
			size[0]=dimensions(stream,false);
			try {
				stream.reset();
				papers.putAll(RoutePaper.read(root,stream));
			} catch (IOException | RuntimeException ex) {
				EmtraMod.LOGGER.warn("Cannot read route paper from {}",atlas,ex);
			}
		});
		SurfaceLayout layout=SurfaceLayout.parse(root,size[0][0],size[0][1]);
		for (String vehicle:layout.vehicles.keySet()) manifests.put(vehicle,root);
		LAYOUT.vehicles.putAll(layout.vehicles);
		LAYOUT.parts.putAll(layout.parts);
		layout.parts.forEach((key,faces)->PARTS.put(key,new Panel(faces,atlas,papers)));
		layout.vehicles.forEach((id,keys)->VEHICLES.put(id,keys.stream().map(PARTS::get).toList()));
	}

	private static final ThreadLocal<Identifier> CAPTURE_TEXTURE = new ThreadLocal<>();

	public static void captureTexture(Identifier texture) {
		if (texture == null) CAPTURE_TEXTURE.remove();
		else CAPTURE_TEXTURE.set(texture);
	}

	public static Identifier captureTexture() { return CAPTURE_TEXTURE.get(); }

	/** Take over only explicitly registered, single-position content groups. */
	public static boolean capture(Identifier texture,List<String> names,List<String> positions,
			List<PartPosition> normal,List<PartPosition> flipped) {
		if (names.size()!=1 || positions.size()!=1 || normal.size()+flipped.size()!=1 || texture==null) return false;
		String group = names.get(0);
		if (!group.equals("LINEDEST") && !group.equals("PINFO") && !group.startsWith("SFRAME")) return false;
		Panel panel = PARTS.get(new Key(texture.getNamespace()+":"+texture.getPath(),group,positions.get(0)));
		if (panel == null) return false;
		boolean flip = !flipped.isEmpty();
		PartPositionAccessor pos = (PartPositionAccessor)(Object)(flip ? flipped : normal).get(0);
		if (pos.emtra$x()!=0 || pos.emtra$y()!=0 || pos.emtra$z()!=0) return false;
		panel.flip = flip;
		panel.active = true;
		return true;
	}

	public static MapFormat previewFormat(List<String> cars) {
		for (String car:cars) for (Panel panel:VEHICLES.getOrDefault(car,List.of())) {
			if (!panel.papers.isEmpty()) return panel.papers.get(0).format;
		}
		return new MapFormat(PassengerTextures.fallbackPaper(),RouteDiagram.WIDTH);
	}

	private static final Map<PassengerData,TrainDisplays> DISPLAYS=new WeakHashMap<>();
	private static final class TrainDisplays {
		long frame;
		Identifier routeOverlay;
		final Map<String,PassengerTextures.Display> screens=new HashMap<>();
		final Map<MapFormat,Identifier> maps=new HashMap<>();
	}

	private static final class CarDraw {
		Identifier texture;
		QueuedRenderLayer layer;
		int light;
		boolean flip;
		final List<Quad[]> groups = new ArrayList<>(4);
	}

	private static final List<CarDraw> CAR_DRAWS = new ArrayList<>(16);
	private static int usedCarDraws;

	private static void collectDraw(Identifier texture, QueuedRenderLayer layer, int light, boolean flip, Quad[] quads) {
		if (quads.length == 0) return;
		for (int i = 0; i < usedCarDraws; i++) {
			CarDraw d = CAR_DRAWS.get(i);
			if (d.layer == layer && d.light == light && d.flip == flip && d.texture.equals(texture)) {
				d.groups.add(quads);
				return;
			}
		}
		CarDraw draw;
		if (usedCarDraws == CAR_DRAWS.size()) {
			draw = new CarDraw();
			CAR_DRAWS.add(draw);
		} else {
			draw = CAR_DRAWS.get(usedCarDraws);
			draw.groups.clear();
		}
		usedCarDraws++;
		draw.texture = texture;
		draw.layer = layer;
		draw.light = light;
		draw.flip = flip;
		draw.groups.add(quads);
	}

	private static void flushCarDraws(StoredMatrixTransformations transform, double offset) {
		for (int i = 0; i < usedCarDraws; i++) {
			CarDraw d = CAR_DRAWS.get(i);
			final boolean flip = d.flip;
			final int light = d.light;
			final int count = d.groups.size();
			if (count == 1) {
				final Quad[] quads = d.groups.get(0);
				MainRenderer.scheduleRender(d.texture, false, d.layer, (g, camera) -> {
					transform.transform(g, camera);
					if (flip) g.rotateYDegrees(180);
					g.translate(0, -offset, 0);
					drawQuads(g, quads, light);
					g.pop();
				});
			} else {
				final Quad[][] merged = d.groups.toArray(new Quad[count][]);
				MainRenderer.scheduleRender(d.texture, false, d.layer, (g, camera) -> {
					transform.transform(g, camera);
					if (flip) g.rotateYDegrees(180);
					g.translate(0, -offset, 0);
					for (int k = 0; k < merged.length; k++) {
						drawQuads(g, merged[k], light);
					}
					g.pop();
				});
			}
			d.groups.clear();
			d.texture = null;
		}
		usedCarDraws = 0;
	}

	private static void drawQuads(org.mtr.mapping.mapper.GraphicsHolder g, Quad[] quads, int light) {
		for (int i = 0, n = quads.length; i < n; i++) {
			Quad quad = quads[i];
			float[] v = quad.xyz;
			UV uv = quad.uv;
			if (quad.tilt != 0) {
				g.push();
				g.rotateZRadians(quad.tilt);
			}
			g.drawTextureInWorld(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11],
					uv.u1(), uv.v1(), uv.u2(), uv.v2(), quad.west ? Direction.WEST : Direction.EAST, -1, light);
			if (quad.tilt != 0) g.pop();
		}
	}

	public static void render(String id,int car,StoredMatrixTransformations transform,VehicleExtension vehicle,Vector center,double offset) {
		if (RailRenderCache.isShadowPass()) return;
		List<Panel> panels=VEHICLES.get(id);
		if (panels==null || panels.isEmpty()) return;
		boolean screensVisible=RailRenderCache.dynamicScreenVisible(center.x,center.y,center.z);
		var extra=vehicle.vehicleExtraData;
		PassengerData data=PassengerData.of(extra);
		boolean onRoute=vehicle.getIsOnRoute();
		boolean powered=data.powered(onRoute);
		PassengerSettings s=data.settings();
		TrainDisplays displays=DISPLAYS.computeIfAbsent(data,unused->new TrainDisplays());
		long frame=RailRenderCache.currentFrameId();
		if (frame==0 || displays.frame!=frame) {
			displays.frame=frame;
			displays.screens.clear();
			displays.routeOverlay=null;
			displays.maps.clear();
		}
		usedCarDraws = 0;
		for (int pi = 0, pn = panels.size(); pi < pn; pi++) {
			Panel panel = panels.get(pi);
			Face first = panel.firstFace;
			if (!panel.active || !first.visible(s,screensVisible)) continue;
			if (first.poster()) {
				List<Batch> batches = panel.posterBatches(s,id,car);
				for (int bi = 0, bn = batches.size(); bi < bn; bi++) {
					Batch batch = batches.get(bi);
					collectDraw(batch.texture, QueuedRenderLayer.INTERIOR, 0xf000f0, panel.flip, batch.quads);
				}
			} else if (!panel.papers.isEmpty()) {
				boolean emissive = first.emissive(s);
				QueuedRenderLayer layer = emissive ? QueuedRenderLayer.LIGHT : QueuedRenderLayer.INTERIOR;
				// MTR ModelPropertiesPart uses 0xF000B0 for an in-service INTERIOR surface.
				int light = layer == QueuedRenderLayer.INTERIOR ? 0xf000b0 : 0xf000f0;
				for (int bi = 0, bn = panel.papers.size(); bi < bn; bi++) {
					PaperBatch batch = panel.papers.get(bi);
					Identifier map=displays.maps.get(batch.format);
					if (map==null) {
						map=PassengerTextures.vehicleMap(data,onRoute,extra,batch.format);
						displays.maps.put(batch.format,map);
					}
					// Printed signs use the shaded cabin layer like posters, independent of tunnel light.
					collectDraw(map, layer, light, panel.flip, batch.quads);
				}
				if (s.scriptedMap() && powered) {
					if (displays.routeOverlay==null)
						displays.routeOverlay=PassengerTextures.routeOverlay(s,vehicle.getId(),data.departure(),extra,onRoute ? extra.getThisRouteId() : data.depotRoute());
					if (displays.routeOverlay!=null) collectDraw(displays.routeOverlay, QueuedRenderLayer.LIGHT_TRANSLUCENT, 0xf000f0, panel.flip, panel.script);
				}
			} else if (first.kind().equals("PINFO")) {
				List<ScreenBatch> batches = panel.screenBatches(s,id,car);
				for (int bi = 0, bn = batches.size(); bi < bn; bi++) {
					ScreenBatch batch = batches.get(bi);
					var screen=displays.screens.get(batch.target);
					if (screen==null) {
						screen=PassengerTextures.vehicleDisplay(batch.settings==null ? s : batch.settings,vehicle.getId(),
								powered ? data.departure() : -1,batch.target,extra);
						displays.screens.put(batch.target,screen);
					}
					collectDraw(screen.base(), QueuedRenderLayer.LIGHT, 0xf000f0, panel.flip, batch.base);
					if (screen.script()!=null) collectDraw(screen.script(), QueuedRenderLayer.LIGHT_TRANSLUCENT, 0xf000f0, panel.flip, batch.script);
					if (screen.watermark()!=null) collectDraw(screen.watermark(), QueuedRenderLayer.LIGHT_TRANSLUCENT, 0xf000f0, panel.flip, batch.watermark);
				}
			}
		}
		if (usedCarDraws > 0) {
			flushCarDraws(transform, offset);
		}
	}

	private record ScreenBatch(String target,PassengerSettings settings,Quad[] base,Quad[] script,Quad[] watermark) {}
	private record PaperBatch(MapFormat format,Quad[] quads) {}
	private record Quad(float[] xyz,UV uv,float tilt,boolean west) {
		Quad(float[] xyz,UV uv) { this(xyz,uv,0,xyz[0]>0); }
	}
	private record Batch(Identifier texture,Quad[] quads) {}

	private static final class Panel {
		final List<Face> faces;
		final Face firstFace;
		final Quad[] content,script,watermark;
		final List<ScreenBatch> shared;
		final Map<PassengerSettings,Map<String,List<ScreenBatch>[]>> screens=new WeakHashMap<>();
		final List<PaperBatch> papers;
		final Identifier atlas;
		// Rebuild only when a train's settings change. Do not retain old settings across MTR updates.
		final Map<PassengerSettings,Map<String,List<Batch>[]>> batches=new WeakHashMap<>();
		private PassengerSettings lastPosterSettings,lastScreenSettings;
		private String lastPosterId,lastScreenId;
		private List<Batch>[] lastPosterCars;
		private List<ScreenBatch>[] lastScreenCars;
		boolean active,flip;

		Panel(List<Face> faces,Identifier atlas,Map<String,Paint> backgrounds) {
			this.faces=faces;
			this.firstFace=faces.get(0);
			this.atlas=atlas;
			content=faces.stream().map(face->new Quad(face.xyz(),UV.FULL)).toArray(Quad[]::new);
			boolean lcd=firstFace.kind().equals("PINFO");
			script=lcd || firstFace.kind().equals("LINEDEST") ? faces.stream().map(f->new Quad(f.overlay(UV.FULL,.0005f),UV.FULL)).toArray(Quad[]::new) : new Quad[0];
			watermark=lcd ? faces.stream().map(f->new Quad(f.overlay(PassengerDisplay.WATERMARK,.001f),UV.FULL)).toArray(Quad[]::new) : new Quad[0];
			shared=List.of(new ScreenBatch("",null,content,script,watermark));
			Map<MapFormat,List<Quad>> groups=new LinkedHashMap<>();
			for (Face face:faces) {
				if (!face.kind().equals("LINEDEST")) continue;
				Paint paper=backgrounds.getOrDefault(face.id(),PassengerTextures.fallbackPaper());
				var plane=face.paperPlane();
				groups.computeIfAbsent(new MapFormat(paper,face.routeWidth()),unused->new ArrayList<>()).add(
						new Quad(plane.xyz(),UV.FULL,plane.tilt(),face.xyz()[0]>0));
			}
			papers=groups.entrySet().stream().map(e->new PaperBatch(e.getKey(),e.getValue().toArray(Quad[]::new))).toList();
		}

		@SuppressWarnings("unchecked")
		List<ScreenBatch> screenBatches(PassengerSettings s,String id,int car) {
			if (s.screens.isEmpty()) return shared;
			List<ScreenBatch>[] cars;
			if (lastScreenSettings==s && id.equals(lastScreenId)) {
				cars=lastScreenCars;
			} else {
				var byVehicle=screens.computeIfAbsent(s,k->new HashMap<>());
				cars=byVehicle.get(id);
				if (cars==null) {
					cars=(List<ScreenBatch>[])new List[Math.max(8,car+1)];
					byVehicle.put(id,cars);
				}
				lastScreenSettings=s;
				lastScreenId=id;
				lastScreenCars=cars;
			}
			if (car>=0 && car<cars.length && cars[car]!=null) return cars[car];
			if (car>=cars.length) {
				cars=Arrays.copyOf(cars,Math.max(cars.length*2,car+1));
				screens.get(s).put(id,cars);
				lastScreenCars=cars;
			}
			record Accum(String target,PassengerSettings settings,List<Quad> base,List<Quad> script,List<Quad> watermark) {}
			Map<String,Accum> grouped=new LinkedHashMap<>();
			var targets=s.playbackTargets();
			for (int i=0;i<faces.size();i++) {
				String key=faces.get(i).key(id,car);
				String target=targets.getOrDefault(key,"");
				Accum batch=grouped.computeIfAbsent(target,k->new Accum(k,k.isEmpty() ? null : s.forScreen(k),
						new ArrayList<>(),new ArrayList<>(),new ArrayList<>()));
				batch.base.add(content[i]);
				batch.script.add(script[i]);
				batch.watermark.add(watermark[i]);
			}
			List<ScreenBatch> result=new ArrayList<>(grouped.size());
			for (Accum a:grouped.values()) {
				result.add(new ScreenBatch(a.target,a.settings,a.base.toArray(Quad[]::new),
						a.script.toArray(Quad[]::new),a.watermark.toArray(Quad[]::new)));
			}
			if (car>=0) cars[car]=result;
			return result;
		}

		@SuppressWarnings("unchecked")
		List<Batch> posterBatches(PassengerSettings settings,String id,int car) {
			List<Batch>[] cars;
			if (lastPosterSettings==settings && id.equals(lastPosterId)) {
				cars=lastPosterCars;
			} else {
				var byVehicle=batches.computeIfAbsent(settings,k->new HashMap<>());
				cars=byVehicle.get(id);
				if (cars==null) {
					cars=(List<Batch>[])new List[Math.max(8,car+1)];
					byVehicle.put(id,cars);
				}
				lastPosterSettings=settings;
				lastPosterId=id;
				lastPosterCars=cars;
			}
			if (car>=0 && car<cars.length && cars[car]!=null) return cars[car];
			if (car>=cars.length) {
				cars=Arrays.copyOf(cars,Math.max(cars.length*2,car+1));
				batches.get(settings).put(id,cars);
				lastPosterCars=cars;
			}
			Map<Identifier,List<Quad>> byTexture=new LinkedHashMap<>();
			for (int i=0,n=faces.size();i<n;i++) {
				Face face=faces.get(i);
				String key=face.key(id,car);
				String name=settings.posters.getOrDefault(key,settings.poster);
				Image image=settings.enabled ? POSTERS.get(name) : null;
				var tileList=tiles(image,atlas,face.original(),face.width(),face.height(),settings.sizing(key));
				for (int ti=0,tn=tileList.size();ti<tn;ti++) {
					var tile=tileList.get(ti);
					byTexture.computeIfAbsent(tile.texture,k->new ArrayList<>())
							.add(new Quad(face.vertices(tile.bounds),tile.source));
				}
			}
			List<Batch> result=new ArrayList<>(byTexture.size());
			byTexture.forEach((texture,quads)->result.add(new Batch(texture,quads.toArray(Quad[]::new))));
			if (car>=0) cars[car]=result;
			return result;
		}
	}
}
