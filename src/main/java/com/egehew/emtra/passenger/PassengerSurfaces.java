package com.egehew.emtra.passenger;

import com.egehew.emtra.EmtraMod;
import com.egehew.emtra.render.RailRenderCache;
import org.mtr.core.tool.Vector;
import com.egehew.emtra.passenger.SurfaceLayout.*;
import com.egehew.emtra.render.mixin.PartPositionAccessor;
import org.mtr.libraries.com.google.gson.*;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Identifier;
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
	private static final Map<String,JsonObject> CABINS=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	public static Identifier cabin(Slot screen) {
		if (screen==null) return null;
		JsonObject manifest=CABINS.get(screen.vehicle());
		return manifest==null ? null : PassengerTextures.cabin(manifest,screen);
	}

	private static final Map<String,MultimediaScript> SCRIPTS=new HashMap<>();
	public static MultimediaScript script(String id) { return SCRIPTS.get(id); }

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
		SCRIPTS.values().forEach(script->script.setTrusted(false));
		SCRIPTS.clear();
		CABINS.clear();
		DISPLAYS.clear();
		PassengerTextures.clear();
		PassengerTextures.loadPaper();
		ResourceManagerHelper.readResource(new Identifier("mtr","font/noto-sans-semibold.ttf"),RouteDiagram::loadFont);
		ResourceManagerHelper.readDirectory("emtra", (id,in) -> {
			if (!id.getPath().endsWith("_surfaces.json")) return;
			try {
				load(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
			} catch (RuntimeException e) {
				EmtraMod.LOGGER.warn("Invalid EMTRA vehicle surfaces {}",id.getPath(),e);
			}
		});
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
				}
			});
		}
	}

	static void load(JsonObject root) {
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
		if (root.has("model") && root.get("model").isJsonPrimitive() && root.get("model").getAsString().endsWith(".bbmodel"))
			for (String vehicle:layout.vehicles.keySet()) CABINS.put(vehicle,root);
		LAYOUT.vehicles.putAll(layout.vehicles);
		LAYOUT.parts.putAll(layout.parts);
		layout.parts.forEach((key,faces)->PARTS.put(key,new Panel(faces,atlas,papers)));
		layout.vehicles.forEach((id,keys)->VEHICLES.put(id,keys.stream().map(PARTS::get).toList()));
	}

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

	public static Paint previewPaper(List<String> cars) {
		for (String car:cars) for (Panel panel:VEHICLES.getOrDefault(car,List.of())) {
			if (!panel.papers.isEmpty()) return panel.papers.get(0).paper;
		}
		return PassengerTextures.fallbackPaper();
	}

	private static final Map<PassengerData,TrainDisplays> DISPLAYS=new WeakHashMap<>();
	private static final class TrainDisplays {
		long frame;
		Identifier map,routeOverlay;
		final Map<String,PassengerTextures.Display> screens=new HashMap<>();
		final Map<Paint,Identifier> printed=new HashMap<>();
	}

	public static void render(String id,int car,StoredMatrixTransformations transform,VehicleExtension vehicle,Vector center,double offset) {
		List<Panel> panels=VEHICLES.get(id);
		if (panels==null) return;
		boolean screensVisible=RailRenderCache.dynamicScreenVisible(center.x,center.y,center.z);
		var extra=vehicle.vehicleExtraData;
		PassengerData data=PassengerData.of(extra);
		PassengerSettings s=data.settings();
		TrainDisplays displays=DISPLAYS.computeIfAbsent(data,unused->new TrainDisplays());
		long frame=RailRenderCache.currentFrameId();
		if (frame==0 || displays.frame!=frame) {
			displays.frame=frame;
			displays.screens.clear();
			displays.map=null;
			displays.routeOverlay=null;
			displays.printed.clear();
		}
		for (Panel panel:panels) {
			Face first=panel.faces.get(0);
			if (!panel.active || !first.visible(s,screensVisible)) continue;
			if (first.poster()) {
				for (var batch:panel.posterBatches(s,id,car)) {
					panel.schedule(transform,offset,batch.texture,false,batch.quads);
				}
			} else if (!s.digitalMap() && !panel.papers.isEmpty()) {
				for (PaperBatch batch:panel.papers) {
					Identifier map=displays.printed.get(batch.paper);
					if (map==null) {
						map=PassengerTextures.vehicleMap(data,vehicle.getIsOnRoute(),extra,batch.paper);
						displays.printed.put(batch.paper,map);
					}
					panel.schedule(transform,offset,map,false,batch.quads);
				}
			} else if (first.kind().equals("PINFO")) {
				for (ScreenBatch batch:panel.screenBatches(s,id,car)) {
					var screen=displays.screens.get(batch.target);
					if (screen==null) {
						screen=PassengerTextures.vehicleDisplay(batch.settings==null ? s : batch.settings,vehicle.getId(),
								vehicle.getIsOnRoute() ? data.departure() : -1,batch.target,extra);
						displays.screens.put(batch.target,screen);
					}
					panel.schedule(transform,offset,screen.base(),true,batch.base);
					if (screen.script()!=null) panel.schedule(transform,offset,screen.script(),QueuedRenderLayer.LIGHT_TRANSLUCENT,batch.script);
					if (screen.watermark()!=null) panel.schedule(transform,offset,screen.watermark(),QueuedRenderLayer.LIGHT_TRANSLUCENT,batch.watermark);
				}
			} else {
				if (displays.map==null) {
					displays.map=PassengerTextures.vehicleMap(data,vehicle.getIsOnRoute(),extra,PassengerTextures.fallbackPaper());
					if (s.scriptedMap() && vehicle.getIsOnRoute())
						displays.routeOverlay=PassengerTextures.routeOverlay(s,vehicle.getId(),data.departure(),extra,extra.getThisRouteId());
				}
				panel.schedule(transform,offset,displays.map,first.emissive(s),panel.content);
				if (displays.routeOverlay!=null) panel.schedule(transform,offset,displays.routeOverlay,QueuedRenderLayer.LIGHT_TRANSLUCENT,panel.script);
			}
		}
	}

	private record ScreenBatch(String target,PassengerSettings settings,List<Quad> base,List<Quad> script,List<Quad> watermark) {}
	private record PaperBatch(Paint paper,List<Quad> quads) {}
	private record Quad(float[] xyz,UV uv,float tilt,boolean west) {
		Quad(float[] xyz,UV uv) { this(xyz,uv,0,xyz[0]>0); }
	}
	private record Batch(Identifier texture,List<Quad> quads) {}

	private static final class Panel {
		final List<Face> faces;
		final List<Quad> content,script,watermark;
		final List<ScreenBatch> shared;
		final Map<PassengerSettings,Map<String,Map<Integer,List<ScreenBatch>>>> screens=new WeakHashMap<>();
		final List<PaperBatch> papers;
		final Identifier atlas;
		// Rebuild only when a train's settings change. Do not retain old settings across MTR updates.
		final Map<PassengerSettings,Map<String,Map<Integer,List<Batch>>>> batches=new WeakHashMap<>();
		boolean active,flip;

		Panel(List<Face> faces,Identifier atlas,Map<String,Paint> backgrounds) {
			this.faces=faces;
			this.atlas=atlas;
			content=faces.stream().map(face->new Quad(face.xyz(),UV.FULL)).toList();
			boolean lcd=faces.get(0).kind().equals("PINFO");
			script=lcd || faces.get(0).kind().equals("LINEDEST") ? faces.stream().map(f->new Quad(f.overlay(UV.FULL,.0005f),UV.FULL)).toList() : List.of();
			watermark=lcd ? faces.stream().map(f->new Quad(f.overlay(PassengerDisplay.WATERMARK,.001f),UV.FULL)).toList() : List.of();
			shared=List.of(new ScreenBatch("",null,content,script,watermark));
			Map<Paint,List<Quad>> groups=new LinkedHashMap<>();
			for (Face face:faces) {
				if (!face.kind().equals("LINEDEST")) continue;
				Paint paper=backgrounds.getOrDefault(face.id(),PassengerTextures.fallbackPaper());
				var plane=face.paperPlane();
				groups.computeIfAbsent(paper,unused->new ArrayList<>()).add(
						new Quad(plane.xyz(),UV.FULL,plane.tilt(),face.xyz()[0]>0));
			}
			papers=groups.entrySet().stream().map(e->new PaperBatch(e.getKey(),e.getValue())).toList();
		}

		List<ScreenBatch> screenBatches(PassengerSettings s,String id,int car) {
			if (s.screens.isEmpty()) return shared;
			var cars=screens.computeIfAbsent(s,k->new HashMap<>()).computeIfAbsent(id,k->new HashMap<>());
			var existing=cars.get(car);
			if (existing!=null) return existing;
			Map<String,ScreenBatch> grouped=new LinkedHashMap<>();
			for (int i=0;i<faces.size();i++) {
				String key=faces.get(i).key(id,car);
				String target=s.screens.containsKey(key) ? key : "";
				ScreenBatch batch=grouped.computeIfAbsent(target,k->new ScreenBatch(k,k.isEmpty() ? null : s.forScreen(k),
						new ArrayList<>(),new ArrayList<>(),new ArrayList<>()));
				batch.base.add(content.get(i));
				batch.script.add(script.get(i));
				batch.watermark.add(watermark.get(i));
			}
			var result=List.copyOf(grouped.values());
			cars.put(car,result);
			return result;
		}

		List<Batch> posterBatches(PassengerSettings settings,String id,int car) {
			Map<Integer,List<Batch>> cars=batches.computeIfAbsent(settings,k->new HashMap<>())
					.computeIfAbsent(id,k->new HashMap<>());
			List<Batch> cached=cars.get(car);
			if (cached!=null) return cached;
			Map<Identifier,List<Quad>> byTexture=new LinkedHashMap<>();
			for (Face face:faces) {
				String key=face.key(id,car);
				String name=settings.posters.getOrDefault(key,settings.poster);
				Image image=settings.enabled ? POSTERS.get(name) : null;
				for (var tile:tiles(image,atlas,face.original(),face.width(),face.height(),settings.sizing(key))) {
					byTexture.computeIfAbsent(tile.texture,k->new ArrayList<>())
							.add(new Quad(face.vertices(tile.bounds),tile.source));
				}
			}
			List<Batch> result=new ArrayList<>();
			byTexture.forEach((texture,quads)->result.add(new Batch(texture,quads)));
			cars.put(car,result);
			return result;
		}

		void schedule(StoredMatrixTransformations transform,double offset,Identifier texture,boolean lit,List<Quad> quads) {
			schedule(transform,offset,texture,lit ? QueuedRenderLayer.LIGHT : QueuedRenderLayer.INTERIOR,quads);
		}

		void schedule(StoredMatrixTransformations transform,double offset,Identifier texture,QueuedRenderLayer layer,List<Quad> quads) {
			MainRenderer.scheduleRender(texture,false,layer,(g,camera)->{
				transform.transform(g,camera);
				if (flip) g.rotateYDegrees(180);
				g.translate(0,-offset,0);
				for (Quad quad:quads) {
					float[] v=quad.xyz;
					UV uv=quad.uv;
					if (quad.tilt!=0) {
						g.push();
						g.rotateZRadians(quad.tilt);
					}
					g.drawTextureInWorld(v[0],v[1],v[2], v[3],v[4],v[5], v[6],v[7],v[8], v[9],v[10],v[11],
							uv.u1(),uv.v1(),uv.u2(),uv.v2(),quad.west ? Direction.WEST : Direction.EAST,-1,0xf000f0);
					if (quad.tilt!=0) g.pop();
				}
				g.pop();
			});
		}
	}
}
