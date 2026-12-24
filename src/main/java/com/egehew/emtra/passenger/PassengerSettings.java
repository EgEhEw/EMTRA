package com.egehew.emtra.passenger;

import org.mtr.libraries.com.google.gson.Gson;
import org.mtr.libraries.com.google.gson.annotations.SerializedName;
import java.util.*;
import java.util.regex.Pattern;

/** Mutable only in the editor. Publish a validated copy when saving. */
public final class PassengerSettings {
	private static final Gson JSON = new Gson();
	private static final Pattern RESOURCE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+[.](png|gif)");
	public enum Mode {
		AUTO, @SerializedName(value="MANUAL",alternate={"MULTIPLE"}) MANUAL, IMAGE, OFF
	}
	public enum BootStyle {
		LINUX("Linux"), WINDOWS_XP("Windows XP"), WINDOWS_10("Windows 10");
		public final String label;
		BootStyle(String label) { this.label=label; }
		public boolean windows() { return this==WINDOWS_XP || this==WINDOWS_10; }
	}
	public enum Bootloader {
		SYSTEMD("systemd-boot"), GRUB("GRUB");
		public final String label;
		Bootloader(String label) { this.label=label; }
	}
	public enum Sizing {
		FIT("Fit"), STRETCH("Stretch"), CROP("Crop");
		public final String label;
		Sizing(String label) { this.label=label; }
		public Sizing next() { return values()[(ordinal()+1)%values().length]; }
	}
	public Mode mode = Mode.AUTO;
	public Sizing mapSizing=Sizing.FIT;
	public BootStyle bootStyle=BootStyle.LINUX;
	public Bootloader bootloader=Bootloader.SYSTEMD;
	public String script="";
	public boolean activation, scripted;
	public String routeScript="";
	public void cyclePanel() {
		if (scripted) { scripted=false; digital=false; }
		else if (digital) scripted=true;
		else digital=true;
	}
	public boolean scriptedMap() { return scripted && enabled && (mode==Mode.AUTO || mode==Mode.MANUAL); }
	public boolean watermark() { return bootStyle==BootStyle.WINDOWS_10 && activation; }
	public boolean digitalMap() { return mode!=Mode.IMAGE && digital; }
	public List<Long> routes = new ArrayList<>();
	public boolean enabled = true, progress, reverse, badges = true, transfers = true, labelsAbove = true;
	public boolean digital, roundBadge=true, alternating=true;
	public int font = 100;
	public boolean screen = true, boot = true;
	public int seconds = 20, brightness = 100, ips = 2;
	public String map = "", wallpaper = "", poster = "";
	public Map<String,String> posters = new LinkedHashMap<>();
	public Map<String,Sizing> posterSizing = new LinkedHashMap<>();

	public Sizing sizing(String key) { return posterSizing.getOrDefault(key,Sizing.FIT); }

	public void setSizing(List<SurfaceLayout.Slot> frames,Sizing sizing) {
		for (var frame:frames) {
			if (sizing==Sizing.FIT) posterSizing.remove(frame.key());
			else posterSizing.put(frame.key(),sizing);
		}
	}

	// null follows the active resource packs. An empty selection explicitly disables randomization.
	public Set<String> posterPool;
	public List<String> media = new ArrayList<>();

	public static final class Content {
		public List<String> media=new ArrayList<>();
		public String script="";
	}
	public Map<String,Content> screens=new LinkedHashMap<>();

	public List<String> playlist(String key) {
		var content=screens.get(key);
		return content==null ? media : content.media;
	}
	public String script(String key) {
		var content=screens.get(key);
		return content==null ? script : content.script;
	}

	// Copy inherited content only when the editor changes a specific display.
	private Content edit(String key) {
		return screens.computeIfAbsent(key,unused->{
			Content c=new Content();
			c.media.addAll(media);
			c.script=script;
			return c;
		});
	}
	public List<String> editPlaylist(String key) { return key.isEmpty() ? media : edit(key).media; }
	public void setScript(String key,String id) {
		if (key.isEmpty()) script=id;
		else edit(key).script=id;
	}

	public void toggleMedia(Collection<String> keys,String item) {
		if (keys.isEmpty() || keys.contains("")) {
			if (!media.remove(item)) media.add(item);
			return;
		}
		boolean allHave=true;
		for (String key:keys) {
			if (!playlist(key).contains(item)) { allHave=false; break; }
		}
		for (String key:keys) {
			var list=editPlaylist(key);
			if (allHave) list.remove(item);
			else if (!list.contains(item)) list.add(item);
		}
	}

	public void clearPlaylists(Collection<String> keys) {
		if (keys.isEmpty() || keys.contains("")) {
			media.clear();
			return;
		}
		for (String key:keys) editPlaylist(key).clear();
	}

	public void setScript(Collection<String> keys,String id) {
		if (keys.isEmpty() || keys.contains("")) {
			script=id;
			return;
		}
		for (String key:keys) setScript(key,id);
	}

	public void resetScreens(Collection<String> keys) {
		for (String key:keys) if (!key.isEmpty()) screens.remove(key);
	}

	// Used only while building render batches. Keep the saved per-screen selections independent.
	private record Program(String script,List<String> media) {}

	public Map<String,String> playbackTargets() {
		Map<Program,String> first=new HashMap<>();
		Map<String,String> targets=new HashMap<>();
		first.put(new Program(script,media),"");
		screens.forEach((key,value)->targets.put(key,
				first.computeIfAbsent(new Program(value.script,value.media),unused->key)));
		return targets;
	}

	// All displays share the power, boot and panel controls.
	public PassengerSettings forScreen(String key) {
		var c=screens.get(key);
		if (c==null) return this;
		var copy=new PassengerSettings();
		copy.enabled=enabled;
		copy.screen=screen;
		copy.boot=boot;
		copy.bootStyle=bootStyle;
		copy.bootloader=bootloader;
		copy.activation=activation;
		copy.seconds=seconds;
		copy.brightness=brightness;
		copy.ips=ips;
		copy.wallpaper=wallpaper;
		copy.media=c.media;
		copy.script=c.script;
		return copy;
	}

	public List<String> availablePosters(List<String> assets) {
		return posterPool==null ? assets : assets.stream().filter(posterPool::contains).toList();
	}

	// Materialize the draw once so all clients and subsequent departures see the same posters.
	public void randomizePosters(List<SurfaceLayout.Slot> slots,List<String> assets,Random random) {
		List<String> bag=new ArrayList<>(availablePosters(assets));
		if (bag.isEmpty()) return;
		for (int i=0;i<slots.size();i++) {
			int index=i%bag.size();
			if (index==0) Collections.shuffle(bag,random);
			posters.put(slots.get(i).key(),bag.get(index));
		}
	}

	public String encode() { return JSON.toJson(this); }

	public static PassengerSettings decode(String raw) {
		try {
			return parse(raw);
		} catch (RuntimeException malformed) {
			return new PassengerSettings();
		}
	}

	static PassengerSettings parse(String raw) {
		var json=org.mtr.libraries.com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
		if (json.has("bootStyle") && "GRUB".equals(json.get("bootStyle").getAsString())) {
			json.addProperty("bootStyle","LINUX");
			json.addProperty("bootloader","GRUB");
		}
		PassengerSettings s = JSON.fromJson(json, PassengerSettings.class);
		if (s == null || s.mode == null || s.bootStyle==null || s.bootloader==null || s.mapSizing==null || s.routes.size() > 4 || s.routes.contains(null)
				|| s.seconds < 5 || s.seconds > 60
				|| s.brightness < 10 || s.brightness > 100 || s.ips < 0 || s.ips > 3
				|| s.font < 60 || s.font > 140
				|| !valid(s.map) || !valid(s.wallpaper) || !valid(s.poster)
				|| s.posterPool!=null && !s.posterPool.stream().allMatch(id->valid(id) && id.contains(":posters/") && id.endsWith(".png"))
				|| s.posterSizing.containsValue(null)
				|| !s.posters.values().stream().allMatch(PassengerSettings::valid)
				|| !s.media.stream().allMatch(PassengerSettings::valid)) throw new IllegalArgumentException("Invalid passenger settings");
		if (s.scripted) s.digital=true;
		if (!MultimediaScript.routeId(s.routeScript)) s.routeScript="";
		if (!MultimediaScript.validId(s.script)) s.script="";
		if (!s.map.endsWith(".png") || !s.map.contains(":route_maps/custom/")) s.map="";
		// Keep the rest of legacy presets when retiring still playlist slides.
		s.media.removeIf(PassengerSettings::invalidMedia);
		s.screens.remove("");
		for (var content:s.screens.values()) {
			if (!MultimediaScript.validId(content.script)) content.script="";
			content.media.removeIf(PassengerSettings::invalidMedia);
		}
		return s;
	}

	private static boolean invalidMedia(String id) {
		return !valid(id) || !id.endsWith(".gif") || !id.contains(":multimedia/media/");
	}

	private static boolean valid(String id) {
		return id != null && (id.isEmpty() || RESOURCE.matcher(id).matches() && !id.contains(".."));
	}
}
