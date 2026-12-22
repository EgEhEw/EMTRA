package com.egehew.emtra.passenger;

import org.mtr.libraries.com.google.gson.Gson;
import java.util.*;
import java.util.regex.Pattern;

/** Mutable only in the editor. Publish a validated copy when saving. */
public final class PassengerSettings {
	private static final Gson JSON = new Gson();
	private static final Pattern RESOURCE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+[.](png|gif)");
	public enum Mode { AUTO, MANUAL, MULTIPLE, IMAGE, OFF }
	public enum Sizing { FIT, STRETCH, CROP }
	public Mode mode = Mode.AUTO;
	public List<Long> routes = new ArrayList<>();
	public boolean enabled = true, progress, reverse, badges = true, transfers = true, labelsAbove = true;
	public boolean digital, roundBadge, alternating=true;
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
		PassengerSettings s = JSON.fromJson(raw, PassengerSettings.class);
		if (s == null || s.mode == null || s.routes.size() > 4 || s.routes.contains(null)
				|| s.seconds < 5 || s.seconds > 60
				|| s.brightness < 10 || s.brightness > 100 || s.ips < 0 || s.ips > 3
				|| s.font < 60 || s.font > 140
				|| !valid(s.map) || !valid(s.wallpaper) || !valid(s.poster)
				|| s.posterPool!=null && !s.posterPool.stream().allMatch(id->valid(id) && id.contains(":posters/") && id.endsWith(".png"))
				|| s.posterSizing.containsValue(null)
				|| !s.posters.values().stream().allMatch(PassengerSettings::valid)
				|| !s.media.stream().allMatch(PassengerSettings::valid)) throw new IllegalArgumentException("Invalid passenger settings");
		// Keep the rest of legacy presets when retiring still playlist slides.
		s.media.removeIf(id->!id.endsWith(".gif") || !id.contains(":multimedia/media/"));
		return s;
	}

	private static boolean valid(String id) {
		return id != null && (id.isEmpty() || RESOURCE.matcher(id).matches() && !id.contains(".."));
	}
}
