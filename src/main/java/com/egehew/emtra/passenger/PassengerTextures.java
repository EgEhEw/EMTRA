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
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** The render thread owns identifiers and uploads. Workers only see immutable route snapshots. */
public final class PassengerTextures {
	private record Diagram(List<SimplifiedRoute> lines, long platform, String number, long active,
			boolean digital, boolean roundBadge, int font, boolean reverse, boolean above, boolean alternating, boolean transfers, boolean badges) {}
	private record Frame(int phase,long minute,int brightness,int ips,String wallpaper) {}
	private static final ExecutorService WORKER=worker("EMTRA passenger displays");
	private static final ExecutorService DECODER=worker("EMTRA media decoder");
	private static ExecutorService worker(String name) {
		return Executors.newSingleThreadExecutor(r -> {
			Thread thread=new Thread(r,name);
			thread.setDaemon(true);
			return thread;
		});
	}
	private static final Map<Object,Entry> CACHE = new LinkedHashMap<>(32,0.75f,true);
	private record MediaKey(String name,int ips,int brightness) {}
	private record Slide(MediaKey key,Session session) {}
	// Settings are immutable while published. The cursors never keep the weak key alive.
	private static final Map<PassengerSettings,MapCursor> MAPS=new WeakHashMap<>();
	// MTR rebuilds the vehicle and its settings on network updates. Keep the clock and
	// writable texture tied to the same trip even when two trains depart together.
	private record Session(long vehicleId,long departure,boolean preview) {}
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
			return digital ? BLACK : blank();
		}

		boolean matches(long active,long platform,String number,PassengerSettings s,MinecraftClientData data) {
			if (key==null || key.active!=active || key.platform!=platform || !Objects.equals(key.number,number)) return false;
			if (s.mode==PassengerSettings.Mode.AUTO) return data.simplifiedRouteIdMap.get(active)==key.lines.get(0);
			int i=0;
			for (int j=0;j<s.routes.size();j++) {
				var route=data.simplifiedRouteIdMap.get(s.routes.get(j).longValue());
				if (route!=null && (i>=key.lines.size() || key.lines.get(i++)!=route)) return false;
				if (s.mode==PassengerSettings.Mode.MANUAL && i>0) break;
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

		void update(PassengerSettings s) {
			if (settings==s) return;
			if (settings!=null) {
				if (!settings.media.equals(s.media) || settings.boot!=s.boot || settings.seconds!=s.seconds) {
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
	private static final Entry BLANK=new Entry();
	private static final Identifier BLACK = new Identifier("emtra","textures/passenger/black.png");
	private static long nextSweep, nextCleanup;

	public static void clear() {
		for (Entry entry : CACHE.values()) release(entry);
		CACHE.clear();
		MAPS.clear();
		release(BLANK);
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
					upload(entry,entry.job.get(),key instanceof Diagram);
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

	// Empty and populated maps share one flat paper sample per resource reload.
	private static Identifier blank() {
		if (BLANK.texture==null) {
			var image=new BufferedImage(1,1,BufferedImage.TYPE_INT_ARGB);
			image.setRGB(0,0,paper.getRGB());
			upload(BLANK,image,false);
		}
		return BLANK.texture;
	}

	public static Identifier vehicleMap(PassengerData data,boolean running,VehicleExtraData extra) {
		PassengerSettings s=data.settings();
		if (s.digital && !running) return BLACK;
		long current=extra.getThisRouteId();
		if (s.mode==PassengerSettings.Mode.AUTO) {
			long next=extra.getNextRouteId(),previous=extra.getPreviousRouteId();
			long route=data.automaticRoute(running,current,next,previous,MinecraftClientData.getInstance().simplifiedRouteIdMap::containsKey);
			if (!running || route==0) return map(s,route,0,data.depotNumber());
			if (route!=current) {
				if (route==next) return map(s,next,extra.getNextPlatformId(),extra.getNextRouteNumber());
				if (route==previous) return map(s,previous,extra.getPreviousPlatformId(),extra.getPreviousRouteNumber());
				return map(s,route,0,data.depotNumber());
			}
		}
		return map(s,current,s.digital && s.progress ? extra.getThisPlatformId() : 0,extra.getThisRouteNumber());
	}

	public static Identifier map(PassengerSettings s,long active,long platform,String number) {
		if (!s.enabled || s.mode==PassengerSettings.Mode.OFF) return s.digital ? BLACK : blank();
		if (s.mode==PassengerSettings.Mode.IMAGE) return asset(s.map,s.digital ? BLACK : blank(),"route_maps/custom");
		var data=MinecraftClientData.getInstance();
		var cursor=MAPS.computeIfAbsent(s,unused->new MapCursor());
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
				if (s.mode==PassengerSettings.Mode.MANUAL && !routes.isEmpty()) break;
			}
		}
		if (routes.isEmpty()) return s.digital ? BLACK : blank();
		Diagram key=new Diagram(routes,progress,number,active,s.digital,s.roundBadge,s.font,s.reverse,s.labelsAbove,s.alternating,s.transfers,s.badges);
		if (!CACHE.containsKey(key) && CACHE.size()>=48) return s.digital ? BLACK : blank();
		cursor.key=key;
		cursor.entry=get(key,CACHE.containsKey(key) ? null : diagram(routes,s,active,number,progress,paper));
		return cursor.visible(s.digital);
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

	private static RouteDiagram.Line line(SimplifiedRoute route,String badge,boolean transfers,long platform) {
		List<RouteDiagram.Stop> stops=new ArrayList<>();
		for (var p : route.getPlatforms()) {
			List<Integer> changes=new ArrayList<>();
			if (transfers) p.forEach((color,names)->{
				if (color!=route.getColor() && !changes.contains(color)) changes.add(color);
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
		var first=line(source,number,false,0);
		for (var route:data.simplifiedRoutes) {
			if (route.getId()==id || route.getPlatforms().size()!=first.stops().size()) continue;
			if (number.equalsIgnoreCase(badge(route,"")) && RouteDiagram.opposite(first,line(route,number,false,0))) return route.getId();
		}
		return 0;
	}

	private static Supplier<BufferedImage> diagram(List<SimplifiedRoute> routes,PassengerSettings s,long active,String number,long platform,Color paper) {
		List<RouteDiagram.Line> lines=new ArrayList<>();
		RouteDiagram.Line activeLine=null;
		for (var route : routes) {
			if (route.getPlatforms().isEmpty()) continue;
			lines.add(line(route,badge(route,route.getId()==active ? number : ""),s.transfers,
					s.digital && s.progress && route.getId()==active ? platform : 0));
			if (route.getId()==active) activeLine=lines.get(lines.size()-1);
		}
		RouteDiagram.Line preferred=activeLine;
		return lines.isEmpty() ? null : ()->RouteDiagram.draw(lines,s,preferred,paper);
	}

	public static Identifier asset(String name,Identifier fallback,String folder) {
		return PassengerSurfaces.hasAsset(name,folder) ? PassengerSurfaces.asset(name) : fallback;
	}

	private static MediaClip clip(MediaKey key,PassengerSettings s) {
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
				if (CLIPS.size()>=6) return null;
			}
			Identifier id=new Identifier(name);
			decode=new Decode(DECODER.submit(()->{
				MediaClip[] result={null};
				ResourceManagerHelper.readResource(id,in->{
					try { result[0]=MediaClip.read(in,s); }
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
		MediaKey key=new MediaKey(name,s.ips,s.brightness);
		MediaClip clip=clip(key,s);
		if (clip==null) return null;
		Entry entry=gifTexture(key,new Session(0,start,true),clip,clip.index(elapsed));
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
		MediaKey key=new MediaKey(advance ? playlist.next() : playlist.current(),s.ips,s.brightness);
		MediaClip clip=clip(key,s);
		if (clip==null) {
			var decode=CLIPS.get(key);
			if (decode!=null && decode.job.isDone() && clip(key,s)==null) {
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
				clip(new MediaKey(playlist.next(),s.ips,s.brightness),s);
				state.prepared=true;
			}
		}
		return touch(entry);
	}

	public static Identifier display(PassengerSettings s,long start) {
		return display(s,new Session(0,start,true));
	}

	public static Identifier vehicleDisplay(PassengerSettings s,long vehicleId,long start) {
		return display(s,new Session(vehicleId,start,false));
	}

	private static Identifier display(PassengerSettings s,Session session) {
		long start=session.departure;
		if (start<0 || !s.enabled || !s.screen) return BLACK;
		long now=System.currentTimeMillis();
		Playback state=PLAYBACK.computeIfAbsent(session,unused->new Playback());
		state.update(s);
		if (state.localLogin==0) state.localLogin=now;
		state.lastUsed=System.nanoTime();
		if (state.current!=null && state.current.texture!=null && now<state.until) return touch(state.current);
		long elapsed=start==0 ? Long.MAX_VALUE : Math.max(0,now-start);
		int phase=PassengerDisplay.frame(elapsed,s);
		boolean login=phase==PassengerDisplay.LOGIN;
		long at=start==0 ? now-state.localLogin-PassengerDisplay.LOGIN_MILLIS : PassengerDisplay.mediaTime(elapsed,s);
		long wait=login ? 60000-now%60000 : s.seconds*5L-elapsed%(s.seconds*5L);
		if (login && !s.media.isEmpty()) {
			if (state.playlist==null) state.playlist=new PassengerDisplay.Playlist(s.media.stream()
					.filter(name->PassengerSurfaces.hasAsset(name,"multimedia/media")).toList());
			if (state.playlist.current()!=null) {
				if (at>=0) return play(s,state,session,now,at);
				wait=Math.min(wait,-at);
			}
		}
		long minute=login ? now/60000 : 0;
		Frame key=new Frame(phase,minute,s.brightness,s.ips,login ? s.wallpaper : "");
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
				clip(new MediaKey(state.playlist.current(),s.ips,s.brightness),s);
		}
		return state.visible();
	}
}
