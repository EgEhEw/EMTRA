package com.egehew.emtra.passenger;

import com.egehew.emtra.EmtraMod;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.NativeImage;
import org.mtr.mapping.holder.NativeImageBackedTexture;
import org.mtr.mapping.mapper.ResourceManagerHelper;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.core.data.SimplifiedRoute;
import org.mtr.core.data.VehicleExtraData;

import javax.imageio.ImageIO;
import org.mtr.libraries.com.google.gson.JsonObject;
import java.awt.Color;
import java.awt.Paint;
import java.awt.TexturePaint;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** The render thread owns identifiers and uploads. Workers only see immutable route snapshots. */
public final class PassengerTextures {
	public record MapFormat(Paint paper,int width) {
		public double ratio() { return width/(double)RouteDiagram.HEIGHT; }
	}
	private record Diagram(int width,List<SimplifiedRoute> lines, long platform, String number, long active,
			Paint paper, boolean digital, boolean roundBadge, int font, boolean reverse, boolean above, boolean alternating, boolean transfers, boolean badges) {}
	private record Frame(int phase,long minute,int brightness,int ips,String wallpaper,PassengerSettings.BootStyle style) {}
	private static final ExecutorService WORKER=worker("EMTRA passenger displays");
	private static final ExecutorService SCRIPT_WORKER=worker("EMTRA multimedia scripts");
	private static final Entry WATERMARK=new Entry();
	private static final ExecutorService CABIN_WORKER=worker("EMTRA cabin preview");
	private static Future<Map<String,BufferedImage>> cabinImages;
	private static JsonObject cabinManifest;
	private static CabinKey pendingCabin;
	private static final Set<CabinKey> missingCabins=new HashSet<>();
	private static long lastCabin;
	private record CabinKey(String model,String atlas,String face) {}

	// Cache only the most recently requested model. Discard its atlas as soon as all views are projected.
	static Identifier cabin(JsonObject root,SurfaceLayout.Slot screen) {
		lastCabin=System.nanoTime();
		String model=root.get("model").getAsString();
		var key=new CabinKey(model,screen.atlas(),screen.face());
		sweep();
		Entry cached=CACHE.get(key);
		if (cached!=null) return touch(cached);
		if (missingCabins.contains(key) || CACHE.size()>=48) return null;
		// A group list can request several models in a single frame. Finish the previous
		// projection before replacing it, even when the next request is for another car.
		if (pendingCabin!=null) {
			if (!cabinImages.isDone()) return null;
			var completed=pendingCabin;
			pendingCabin=null;
			var result=uploadCabin(completed);
			if (completed.equals(key)) return result;
			if (CACHE.size()>=48) return null;
		}
		if (root!=cabinManifest) {
			pendingCabin=key;
			cabinManifest=root;
			cabinImages=CABIN_WORKER.submit(()->{
				Map<String,BufferedImage> images=new HashMap<>();
				ResourceManagerHelper.readResource(new Identifier(model),input->
					ResourceManagerHelper.readResource(new Identifier(screen.atlas()),png->{
						try {
							var atlas=ImageIO.read(png);
							if (atlas!=null) images.putAll(CabinPreview.render(root,input,atlas));
						} catch (Exception e) { EmtraMod.LOGGER.warn("Cannot preview cabin {}",model,e); }
					}));
				return images;
			});
			return null;
		}
		return uploadCabin(key);
	}

	private static Identifier uploadCabin(CabinKey key) {
		if (cabinImages==null) return null;
		try {
			BufferedImage image=cabinImages.get().get(key.face());
			if (image==null) {
				missingCabins.add(key);
				return null;
			}
			var entry=new Entry();
			upload(entry,image,true);
			CACHE.put(key,entry);
			return entry.texture;
		} catch (Exception ex) {
			EmtraMod.LOGGER.warn("Cannot load cabin {}",key.model(),ex);
			missingCabins.add(key);
			cabinImages=null;
			return null;
		}
	}
	private static final ExecutorService DECODER=worker("EMTRA media decoder");
	private static ExecutorService worker(String name) {
		return Executors.newSingleThreadExecutor(r -> {
			Thread thread=new Thread(r,name);
			thread.setDaemon(true);
			return thread;
		});
	}
	private static final Map<Object,Entry> CACHE = new LinkedHashMap<>(32,0.75f,true);
	private record MediaKey(String name,PassengerDisplay.Effects effects,boolean thumbnail) {
		MediaKey(String name,PassengerSettings s) { this(name,new PassengerDisplay.Effects(s.ips,s.brightness),false); }
	}
	private record Slide(MediaKey key,Session session) {}
	// Settings are immutable while published. The cursors never keep the weak key alive.
	private static final Map<MapFormat,Map<PassengerSettings,MapCursor>> MAPS=new HashMap<>();
	// MTR rebuilds the vehicle and its settings on network updates. Keep the clock and
	// writable texture tied to the same trip even when two trains depart together.
	private record Session(long vehicleId,long departure,boolean preview,String target) {}
	private static final Map<Session,Playback> PLAYBACK=new HashMap<>();
	private static final class MapCursor {
		Diagram key;
		Entry entry,previous;
		Identifier visible(boolean digital) {
			if (entry!=null && entry.texture!=null) {
				previous=entry;
				return touch(entry);
			}
			if (entry!=null && entry.job!=null && previous!=null && previous.texture!=null) return touch(previous);
			return digital ? BLACK : blank(key.paper);
		}

		boolean matches(long active,long platform,String number,PassengerSettings s,MinecraftClientData data) {
			if (key==null || key.active!=active || key.platform!=platform || !Objects.equals(key.number,number)) return false;
			if (s.mode==PassengerSettings.Mode.AUTO) return data.simplifiedRouteIdMap.get(active)==key.lines.get(0);
			int i=0;
			for (int j=0;j<s.routes.size();j++) {
				var route=data.simplifiedRouteIdMap.get(s.routes.get(j).longValue());
				if (route!=null && (i>=key.lines.size() || key.lines.get(i++)!=route)) return false;
			}
			return i==key.lines.size();
		}
	}
	private static final class Playback {
		long until,localLogin,lastUsed;
		boolean prepared;
		PassengerSettings settings;
		PassengerDisplay.Playlist playlist;
		Entry current;
		ScriptLayer layer;

		void update(PassengerSettings s) {
			if (settings==s) return;
			if (settings!=null) {
				if (!settings.media.equals(s.media) || settings.bootStyle!=s.bootStyle || settings.bootloader!=s.bootloader || settings.boot!=s.boot || settings.seconds!=s.seconds) {
					playlist=null;
					prepared=false;
					current=null;
					until=0;
				} else if (settings.ips!=s.ips || settings.brightness!=s.brightness || !settings.wallpaper.equals(s.wallpaper)) {
					prepared=false;
					until=0;
				}
			}
			settings=s;
		}

		Identifier visible() {
			return current!=null && current.texture!=null ? touch(current) : BLACK;
		}
	}

	private static final class Decode {
		final Future<MediaClip> job;
		long used;
		Decode(Future<MediaClip> job) { this.job=job; }
	}
	private static final Map<MediaKey,Decode> CLIPS = new LinkedHashMap<>(8,0.75f,true);
	private static final class Entry {
		Identifier texture;
		NativeImageBackedTexture dynamic;
		int index=-1;
		long used;
		Future<BufferedImage> job;
	}
	private static final Identifier PAPER = new Identifier("emtra","textures/passenger/paper.png");
	private static Color paper=RouteDiagram.DEFAULT_PAPER;
	private static final Map<Paint,Entry> BLANKS=new HashMap<>();
	private static final Identifier BLACK = new Identifier("emtra","textures/passenger/black.png");
	private static long nextSweep, nextCleanup;

	private static void releaseCabin() {
		if (cabinImages!=null) cabinImages.cancel(true);
		cabinImages=null;
		cabinManifest=null;
		pendingCabin=null;
		missingCabins.clear();
	}

	public static void clear() {
		releaseCabin();
		for (Entry entry : CACHE.values()) release(entry);
		CACHE.clear();
		MAPS.clear();
		BLANKS.values().forEach(PassengerTextures::release);
		BLANKS.clear();
		release(WATERMARK);
		for (Playback state:PLAYBACK.values()) if (state.layer!=null) state.layer.cancel();
		PLAYBACK.clear();
		CLIPS.values().forEach(decode->decode.job.cancel(true));
		CLIPS.clear();
	}

	private static void release(Entry entry) {
		if (entry.job!=null) entry.job.cancel(false);
		if (entry.texture!=null) {
			MinecraftClient.getInstance().getTextureManager().destroyTexture(entry.texture);
			entry.texture=null;
			entry.dynamic=null;
		}
	}

	public static void sweep() {
		long now=System.nanoTime();
		if (nextSweep!=0 && now<nextSweep) return;
		nextSweep=now+1_000_000_000L;
		if (cabinManifest!=null && now-lastCabin>10_000_000_000L) releaseCabin();
		if (now>=nextCleanup || nextCleanup==0) {
			PLAYBACK.values().removeIf(state->now-state.lastUsed>30_000_000_000L);
			CLIPS.values().removeIf(decode->now-decode.used>10_000_000_000L && decode.job.isDone());
			nextCleanup=now+10_000_000_000L;
		}
		var iterator=CACHE.values().iterator();
		while (iterator.hasNext()) {
			Entry e=iterator.next();
			if (now-e.used>30_000_000_000L || CACHE.size()>24 && now-e.used>500_000_000L) {
				release(e);
				iterator.remove();
			}
		}
	}

	private static void upload(Entry entry,BufferedImage image,boolean filter) {
		int w=image.getWidth(), h=image.getHeight();
		NativeImage pixels=entry.dynamic==null ? new NativeImage(w,h,false) : entry.dynamic.getImage();
		// Both renderers produce standalone TYPE_INT_ARGB images.
		int[] rgb=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
		for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
			int c=rgb[y*w+x];
			pixels.setPixelColor(x,y,(c&0xff00ff00) | (c&255)<<16 | (c>>16&255));
		}
		if (entry.dynamic==null) {
			entry.dynamic=new NativeImageBackedTexture(pixels);
			entry.texture=MinecraftClient.getInstance().getTextureManager().registerDynamicTexture("emtra_passenger",entry.dynamic);
		} else entry.dynamic.upload();
		if (filter) entry.dynamic.setFilter(true,false);
	}

	private static Entry get(Object key, Supplier<BufferedImage> draw) {
		sweep();
		Entry entry=CACHE.get(key);
		if (entry==null && draw!=null && CACHE.size()<48) {
			entry=new Entry();
			entry.job=WORKER.submit(draw::get);
			CACHE.put(key,entry);
		}
		if (entry!=null) {
			entry.used=System.nanoTime();
			if (entry.job!=null && entry.job.isDone()) {
				try {
					BufferedImage image=entry.job.get();
					if (image!=null) upload(entry,image,key instanceof Diagram || key instanceof CustomMap);
				} catch (Exception e) {
					EmtraMod.LOGGER.warn("Cannot draw passenger display",e);
				}
				entry.job=null;
			}
		}
		return entry;
	}

	private static Identifier touch(Entry entry) {
		entry.used=System.nanoTime();
		return entry.texture;
	}

	private static String label(String name) {
		if (name==null) return "";
		return name.split("[|‖]",2)[0].trim();
	}

	static void loadPaper() {
		paper=RouteDiagram.DEFAULT_PAPER;
		ResourceManagerHelper.readResource(PAPER,in->{
			try { paper=RouteDiagram.paperColor(in); }
			catch (Exception ex) { EmtraMod.LOGGER.warn("Cannot load blank route map paper",ex); }
		});
	}

	static Color fallbackPaper() { return paper; }

	private static Identifier blank(Paint background) {
		return BLANKS.computeIfAbsent(background,paint->{
			var entry=new Entry();
			if (paint instanceof TexturePaint tile) upload(entry,tile.getImage(),false);
			else {
				var image=new BufferedImage(1,1,BufferedImage.TYPE_INT_ARGB);
				image.setRGB(0,0,((Color)paint).getRGB());
				upload(entry,image,false);
			}
			return entry;
		}).texture;
	}

	public static Identifier vehicleMap(PassengerData data,boolean running,VehicleExtraData extra,MapFormat format) {
		PassengerSettings s=data.settings();
		if (s.mode==PassengerSettings.Mode.IMAGE) return map(s,0,0,"",format);
		if (s.digital && !data.powered(running)) return BLACK;
		long current=extra.getThisRouteId();
		if (s.mode==PassengerSettings.Mode.AUTO) {
			long next=extra.getNextRouteId(),previous=extra.getPreviousRouteId();
			long route=data.automaticRoute(running,current,next,previous,MinecraftClientData.getInstance().simplifiedRouteIdMap::containsKey);
			if (!running || route==0) return map(s,route,0,data.depotNumber(),format);
			if (route!=current) {
				if (route==next) return map(s,next,extra.getNextPlatformId(),extra.getNextRouteNumber(),format);
				if (route==previous) return map(s,previous,extra.getPreviousPlatformId(),extra.getPreviousRouteNumber(),format);
				return map(s,route,0,data.depotNumber(),format);
			}
		}
		return map(s,current,s.digital && s.progress ? extra.getThisPlatformId() : 0,extra.getThisRouteNumber(),format);
	}

	public static Identifier map(PassengerSettings s,long active,long platform,String number,MapFormat format) {
		Paint paper=s.digitalMap() ? RouteDiagram.DEFAULT_PAPER : format.paper;
		if (!s.enabled || s.mode==PassengerSettings.Mode.OFF) return s.digitalMap() ? BLACK : blank(paper);
		if (s.mode==PassengerSettings.Mode.IMAGE) return customMap(s,format);
		var data=MinecraftClientData.getInstance();
		var cursor=MAPS.computeIfAbsent(format,unused->new WeakHashMap<>()).computeIfAbsent(s,unused->new MapCursor());
		long progress=s.digital && s.progress ? platform : 0;
		if (cursor.matches(active,progress,number,s,data)) {
			if (cursor.entry!=null && cursor.entry.job!=null) cursor.entry=get(cursor.key,null);
			if (cursor.entry!=null && (cursor.entry.texture!=null || cursor.entry.job!=null)) return cursor.visible(s.digital);
		}
		List<SimplifiedRoute> routes=new ArrayList<>(4);
		if (s.mode==PassengerSettings.Mode.AUTO) {
			var route=data.simplifiedRouteIdMap.get(active);
			if (route!=null) routes.add(route);
		} else {
			for (long id : s.routes) {
				var route=data.simplifiedRouteIdMap.get(id);
				if (route!=null) routes.add(route);
			}
		}
		if (routes.isEmpty()) return s.digital ? BLACK : blank(paper);
		Diagram key=new Diagram(format.width,routes,progress,number,active,paper,s.digital,s.roundBadge,s.font,s.reverse,s.labelsAbove,s.alternating,s.transfers,s.badges);
		if (!CACHE.containsKey(key) && CACHE.size()>=48) return s.digital ? BLACK : blank(paper);
		cursor.key=key;
		cursor.entry=get(key,CACHE.containsKey(key) ? null : diagram(routes,s,active,number,progress,paper,format.width));
		return cursor.visible(s.digital);
	}

	private record CustomMap(String name,PassengerSettings.Sizing sizing,MapFormat format) {}

	private static Identifier customMap(PassengerSettings s,MapFormat format) {
		Identifier id=asset(s.map,null,"route_maps/custom");
		if (id==null) return blank(format.paper);
		var key=new CustomMap(s.map,s.mapSizing,format);
		Entry entry=get(key,CACHE.containsKey(key) ? null : ()->{
			BufferedImage[] result={null};
			ResourceManagerHelper.readResource(id,in->{
				try { result[0]=RouteDiagram.custom(ImageIO.read(in),key.sizing,key.format.paper,key.format.width); }
				catch (Exception ex) { EmtraMod.LOGGER.warn("Cannot read custom route PNG {}",id,ex); }
			});
			return result[0];
		});
		return entry==null || entry.texture==null ? blank(format.paper) : touch(entry);
	}

	private static String badge(SimplifiedRoute route,String number) {
		String badge=label(number);
		if (badge.isBlank()) {
			var full=MinecraftClientData.getDashboardInstance().routeIdMap.get(route.getId());
			if (full!=null) badge=label(full.getRouteNumber());
		}
		if (badge.isBlank()) {
			String name=label(route.getName());
			String first=name.split(" ",2)[0];
			badge=first.chars().anyMatch(Character::isDigit) ? first : name;
		}
		return badge;
	}

	private record Service(int color,String name) {}

	private static RouteDiagram.Line line(SimplifiedRoute route,String badge,Map<Service,SimplifiedRoute> transfers,long platform) {
		List<RouteDiagram.Stop> stops=new ArrayList<>();
		for (var p : route.getPlatforms()) {
			List<RouteDiagram.Transfer> changes=new ArrayList<>();
			if (transfers!=null) p.forEach((color,names)->{
				names.forEach(name->{
					if (changes.size()>=4) return;
					var other=transfers.get(new Service(color,label(name)));
					String code=other==null ? label(name).split(" ",2)[0] : badge(other,"");
					if (code.isBlank() || (color==route.getColor() && (other==null || badge.equalsIgnoreCase(code) || other==route))) return;
					var transfer=new RouteDiagram.Transfer(color,code);
					if (!changes.contains(transfer)) changes.add(transfer);
				});
			});
			stops.add(new RouteDiagram.Stop(p.getStationId(),p.getPlatformId(),label(p.getStationName()),changes));
		}
		return new RouteDiagram.Line(badge,route.getColor(),stops,platform!=0 ? route.getPlatformIndex(platform) : -1);
	}

	public static long oppositeRoute(long id) {
		var data=MinecraftClientData.getInstance();
		var source=data.simplifiedRouteIdMap.get(id);
		if (source==null) return 0;
		String number=badge(source,"");
		var first=line(source,number,null,0);
		for (var route:data.simplifiedRoutes) {
			if (route.getId()==id || route.getPlatforms().size()!=first.stops().size()) continue;
			if (number.equalsIgnoreCase(badge(route,"")) && RouteDiagram.opposite(first,line(route,number,null,0))) return route.getId();
		}
		return 0;
	}

	private static Supplier<BufferedImage> diagram(List<SimplifiedRoute> routes,PassengerSettings s,long active,String number,long platform,Paint paper,int width) {
		List<RouteDiagram.Line> lines=new ArrayList<>();
		RouteDiagram.Line activeLine=null;
		// Interchanges provide route names, not numbers. Resolve once per diagram, never per frame.
		Map<Service,SimplifiedRoute> transfers=s.transfers ? new HashMap<>() : null;
		if (transfers!=null) for (var candidate:MinecraftClientData.getInstance().simplifiedRoutes)
			transfers.putIfAbsent(new Service(candidate.getColor(),label(candidate.getName())),candidate);
		for (var route : routes) {
			if (route.getPlatforms().isEmpty()) continue;
			lines.add(line(route,badge(route,route.getId()==active ? number : ""),transfers,
					s.digital && s.progress && route.getId()==active ? platform : 0));
			if (route.getId()==active) activeLine=lines.get(lines.size()-1);
		}
		RouteDiagram.Line preferred=activeLine;
		return lines.isEmpty() ? null : ()->RouteDiagram.draw(lines,s,preferred,paper,width);
	}

	public static Identifier asset(String name,Identifier fallback,String folder) {
		return PassengerSurfaces.hasAsset(name,folder) ? PassengerSurfaces.asset(name) : fallback;
	}

	private static MediaClip clip(MediaKey key) {
		String name=key.name;
		long now=System.nanoTime();
		Decode decode=CLIPS.get(key);
		if (decode==null) {
			// Protect playing clips without stalling a list of many short animations.
			if (CLIPS.size()>=3) {
				var it=CLIPS.values().iterator();
				while (it.hasNext()) {
					var old=it.next();
					if (old.job.isDone() && now-old.used>1_000_000_000L) {
						it.remove();
						break;
					}
				}
				// Thumbnails have a smaller pixel budget and never consume the playback slots.
				long sameType=CLIPS.keySet().stream().filter(k->k.thumbnail==key.thumbnail).count();
				if (sameType>=(key.thumbnail ? 9 : 6)) return null;
			}
			Identifier id=new Identifier(name);
			decode=new Decode(DECODER.submit(()->{
				MediaClip[] result={null};
				ResourceManagerHelper.readResource(id,in->{
					try { result[0]=MediaClip.read(in,key.effects,key.thumbnail); }
					catch (Exception ex) { EmtraMod.LOGGER.warn("Cannot read passenger media {}",name,ex); }
				});
				return result[0];
			}));
			CLIPS.put(key,decode);
		}
		decode.used=now;
		if (!decode.job.isDone()) return null;
		try {
			return decode.job.get();
		} catch (ExecutionException | InterruptedException ex) {
			return null;
		}
	}

	/** Gallery thumbnails and hover previews share an independent looping clock. */
	public static Identifier media(String name,long elapsed,PassengerSettings s,long start) {
		sweep();
		MediaKey key=new MediaKey(name,new PassengerDisplay.Effects(s.ips,s.brightness),true);
		MediaClip clip=clip(key);
		if (clip==null) return null;
		Entry entry=gifTexture(key,new Session(0,start,true,""),clip,clip.index(elapsed));
		return entry==null ? null : touch(entry);
	}

	private static Entry gifTexture(MediaKey key,Session session,MediaClip clip,int index) {
		Slide slide=new Slide(key,session);
		Entry entry=CACHE.get(slide);
		if (entry==null) {
			if (CACHE.size()>=48) return null;
			entry=new Entry();
			CACHE.put(slide,entry);
		}
		if (entry.index!=index) {
			upload(entry,clip.frame(index),true);
			entry.index=index;
		}
		return entry;
	}

	private static Identifier play(PassengerSettings s,Playback state,Session session,long now,long at) {
		sweep();
		var playlist=state.playlist;
		// After the final frame, only request the next clip. The old texture can
		// stay visible without keeping its decoder slot busy while we wait.
		boolean advance=playlist.finished(at);
		MediaKey key=new MediaKey(advance ? playlist.next() : playlist.current(),s);
		MediaClip clip=clip(key);
		if (clip==null) {
			var decode=CLIPS.get(key);
			if (decode!=null && decode.job.isDone() && clip(key)==null) {
				if (advance) playlist.skipNext();
				else playlist.skipBroken();
				state.prepared=false;
			}
			if (playlist.transitioning(at)) state.current=null;
			return state.visible();
		}
		long position=playlist.position(at,clip);
		if (position<0) {
			state.prepared=false;
			state.current=null;
			return BLACK;
		}
		int index=clip.index(position);
		Entry entry=gifTexture(key,session,clip,index);
		if (entry==null) return state.visible();
		state.current=entry;
		state.until=now+clip.remaining(index,position);
		if (!state.prepared && playlist.next()!=null) {
			long preload=clip.duration()-position-4000;
			if (preload>0) state.until=Math.min(state.until,now+preload);
			else {
				clip(new MediaKey(playlist.next(),s));
				state.prepared=true;
			}
		}
		return touch(entry);
	}

	public record Display(Identifier base,Identifier script,Identifier watermark) {}
	private static final Display OFF=new Display(BLACK,null,null);

	private static final class ScriptLayer {
		final MultimediaScript script;
		final boolean trusted;
		MultimediaScript.Trip trip;
		SimplifiedRoute selected;
		List<String> stops=List.of();
		String routeLabel="";
		long changed,next;
		boolean animate=true,failed;
		Future<MultimediaScript.Picture> job;

		ScriptLayer(MultimediaScript script) {
			this.script=script;
			trusted=script.trusted();
		}

		void cancel() {
			if (job!=null) job.cancel(false);
			Entry entry=CACHE.remove(this);
			if (entry!=null) release(entry);
		}

		private MultimediaScript.Trip routeTrip(PassengerSettings s,VehicleExtraData extra,long active,long at) {
			var routes=MinecraftClientData.getInstance().simplifiedRouteIdMap;
			var route=routes.get(active);
			if (s.mode==PassengerSettings.Mode.MANUAL && (route==null || !s.routes.contains(active))) {
				route=null;
				for (long id:s.routes) {
					route=routes.get(id);
					if (route!=null) break;
				}
			}
			if (route==null) return extra==null ? previewTrip(at) : trip(extra);
			if (selected!=route) {
				selected=route;
				routeLabel=badge(route,"");
				List<String> names=new ArrayList<>();
				for (var platform:route.getPlatforms()) names.add(label(platform.getStationName()));
				stops=List.copyOf(names);
			}
			boolean preview=extra==null;
			int index=preview ? (stops.isEmpty() ? -1 : (int)(at/5000%stops.size())) : route.getPlatformIndex(extra.getThisPlatformId());
			boolean doors=preview ? at%5000>=3500 : extra.getDoorMultiplier()>0;
			String current=index<0 || index>=stops.size() ? "" : stops.get(index);
			String next=index<0 || index+1>=stops.size() ? "" : stops.get(index+1);
			return new MultimediaScript.Trip(routeLabel,stops.isEmpty() ? "" : stops.get(stops.size()-1),current,
					doors ? next : current,next,"#"+Integer.toHexString(0x1000000 | (route.getColor()&0xffffff)).substring(1),
					doors,index>=0 && index==stops.size()-1,stops,index);
		}

		Identifier texture(VehicleExtraData extra,long now,long at,PassengerSettings routeSettings,long active) {
			if (failed) return null;
			sweep();
			Entry entry=CACHE.get(this);
			if (entry==null) {
				if (CACHE.size()>=48) return null;
				entry=new Entry();
				CACHE.put(this,entry);
				animate=true;
			}
			if (job!=null && job.isDone()) {
				try {
					var picture=job.get();
					upload(entry,picture.image(),true);
					animate=picture.animate();
				} catch (Exception ex) {
					failed=true;
					EmtraMod.LOGGER.warn("Cannot run multimedia script {}",script.id,ex);
					return null;
				} finally { job=null; }
			}
			if (job==null && now>=next) {
				var data=routeSettings==null ? (extra==null ? previewTrip(at) : trip(extra)) : routeTrip(routeSettings,extra,active,at);
				if (!data.equals(trip)) {
					trip=data;
					changed=now;
					animate=true;
				}
				if (animate) {
					long elapsed=now-changed;
					job=SCRIPT_WORKER.submit(()->script.render(data,elapsed,trusted));
				}
				next=now+(animate ? 50 : 150);
			}
			return touch(entry);
		}
	}

	private static MultimediaScript.Trip previewTrip(long at) {
		boolean doors=at%8000>=5000;
		return new MultimediaScript.Trip("T4","Mescid-i Selam","Fetihkapı",doors ? "Vatan" : "Fetihkapı","Vatan","#ed9600",doors,false);
	}

	private static MultimediaScript.Trip trip(VehicleExtraData extra) {
		boolean doors=extra.getDoorMultiplier()>0;
		String station=label(extra.getThisStationName()),following=label(extra.getNextStationName());
		String number=label(extra.getThisRouteNumber());
		return new MultimediaScript.Trip(number.isEmpty() ? label(extra.getThisRouteName()) : number,
				label(extra.getThisRouteDestination()),station,doors || station.isBlank() ? following : station,following,
				"#"+Integer.toHexString(0x1000000 | (extra.getThisRouteColor()&0xffffff)).substring(1),doors,extra.getIsTerminating());
	}

	private static ScriptLayer layer(Playback state,MultimediaScript script) {
		if (state.layer!=null && (state.layer.script!=script || state.layer.trusted!=script.trusted())) {
			state.layer.cancel();
			state.layer=null;
		}
		if (script==null || script.error()!=null) return null;
		if (state.layer==null) state.layer=new ScriptLayer(script);
		return state.layer;
	}

	public static Identifier routeOverlay(PassengerSettings s,long vehicleId,long start,VehicleExtraData extra,long active) {
		if (!s.scriptedMap() || s.routeScript.isEmpty()) return null;
		var session=new Session(vehicleId,start,extra==null,"route");
		var state=PLAYBACK.computeIfAbsent(session,unused->new Playback());
		state.lastUsed=System.nanoTime();
		var layer=layer(state,PassengerSurfaces.script(s.routeScript));
		long now=System.currentTimeMillis();
		return layer==null ? null : layer.texture(extra,now,Math.max(0,now-start),s,active);
	}

	public static Display display(PassengerSettings s,long start) {
		return display(s,new Session(0,start,true,""),null);
	}

	public static Display vehicleDisplay(PassengerSettings s,long vehicleId,long start,String target,VehicleExtraData extra) {
		return display(s,new Session(vehicleId,start,false,target),extra);
	}

	private static Display display(PassengerSettings s,Session session,VehicleExtraData extra) {
		long start=session.departure;
		if (start<0 || !s.enabled || !s.screen) return OFF;
		long now=System.currentTimeMillis();
		Playback state=PLAYBACK.computeIfAbsent(session,unused->new Playback());
		state.update(s);
		if (state.localLogin==0) state.localLogin=now;
		state.lastUsed=System.nanoTime();
		long elapsed=start==0 ? Long.MAX_VALUE : Math.max(0,now-start);
		long at=start==0 ? now-state.localLogin-PassengerDisplay.LOGIN_MILLIS : PassengerDisplay.mediaTime(elapsed,s);
		Identifier base=background(s,state,session,now,elapsed,at);
		Identifier mark=null,overlay=null;
		if (PassengerDisplay.showWatermark(s,elapsed)) {
			if (WATERMARK.texture==null) upload(WATERMARK,PassengerDisplay.watermarkImage(),true);
			mark=WATERMARK.texture;
		}
		MultimediaScript script=at<0 || s.script.isEmpty() ? null : PassengerSurfaces.script(s.script);
		var layer=layer(state,script);
		if (layer!=null) {
			overlay=layer.texture(extra,now,at,null,0);
			if (overlay!=null && (state.playlist==null || state.playlist.current()==null)) base=BLACK;
		}
		return new Display(base,overlay,mark);
	}

	private static Identifier background(PassengerSettings s,Playback state,Session session,long now,long elapsed,long at) {
		if (state.current!=null && state.current.texture!=null && now<state.until) return touch(state.current);
		int phase=PassengerDisplay.frame(elapsed,s);
		boolean login=phase==PassengerDisplay.LOGIN;
		long wait=login ? 60000-now%60000 : s.seconds*5L-elapsed%(s.seconds*5L);
		if (phase>=BootScreens.XP) wait=Math.min(wait,BootScreens.STEP_MS-elapsed%BootScreens.STEP_MS);
		if (login && !s.media.isEmpty()) {
			if (state.playlist==null) state.playlist=new PassengerDisplay.Playlist(s.media.stream()
					.filter(name->PassengerSurfaces.hasAsset(name,"multimedia/media")).toList());
			if (state.playlist.current()!=null) {
				if (at>=0) return play(s,state,session,now,at);
				wait=Math.min(wait,-at);
			}
		}
		boolean sddm=login && !s.bootStyle.windows();
		long minute=sddm ? now/60000 : 0;
		Frame key=new Frame(phase,minute,s.brightness,s.ips,sddm ? s.wallpaper : "",login ? s.bootStyle : null);
		Identifier background=key.wallpaper.isEmpty() ? null : asset(key.wallpaper,null,"multimedia/wallpapers");
		Entry entry=get(key,CACHE.containsKey(key) ? null : ()->{
			BufferedImage[] wall={null};
			if (background!=null) ResourceManagerHelper.readResource(background,in->{
				try { wall[0]=ImageIO.read(in); }
				catch (Exception ex) { EmtraMod.LOGGER.warn("Unreadable passenger wallpaper",ex); }
			});
			return PassengerDisplay.draw(phase,minute,s,wall[0]);
		});
		if (entry!=null && entry.texture!=null) {
			state.current=entry;
			state.until=now+wait;
			// Start decoding only once login is visible so it cannot delay the boot sequence.
			if (login && at<0 && state.playlist!=null && state.playlist.current()!=null)
				clip(new MediaKey(state.playlist.current(),s));
		}
		return state.visible();
	}
}
