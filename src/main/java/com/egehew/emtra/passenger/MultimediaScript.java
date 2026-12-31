package com.egehew.emtra.passenger;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Sandboxed packs are parsed as a closed subset of JS. No host objects or JS engine enter this path. */
public final class MultimediaScript {
	public static final String FOLDER="multimedia/scripts", ROUTES="route_maps/scripts";
	private static final Pattern ID=Pattern.compile("[a-z0-9_.-]+:"+FOLDER+"/[a-z0-9_./-]+[.]js");
	public static boolean validId(String id) {
		return id!=null && id.length()<=256 && !id.contains("..") && ID.matcher(id).matches();
	}
	private static final Pattern ROUTE_ID=Pattern.compile("[a-z0-9_.-]+:"+ROUTES+"/[a-z0-9_./-]+[.]js");
	public static boolean routeId(String id) {
		return id!=null && id.length()<=256 && !id.contains("..") && ROUTE_ID.matcher(id).matches();
	}
	public record Trip(String route,String destination,String station,String nextStop,String followingStop,
			String color,boolean doorsOpen,boolean terminating,List<String> stops,int stopIndex) {
		public Trip(String route,String destination,String station,String nextStop,String followingStop,
				String color,boolean doorsOpen,boolean terminating) {
			this(route,destination,station,nextStop,followingStop,color,doorsOpen,terminating,List.of(),-1);
		}
	}
	public record Picture(BufferedImage image,boolean animate) {}
	public final String id,hash;
	final String source;
	private final List<Command> commands=new ArrayList<>();
	private final String error;
	private static volatile boolean trusted;
	private static volatile long generation;
	public static long generation() { return generation; }
	public static boolean sandboxed() { return !trusted; }
	public static void setSandboxed(boolean enabled) {
		trusted=!enabled && TrustedScript.available();
	}
	static void reloadSandbox() {
		trusted=false;
		generation++;
	}

	// Resolve only fixed loader IDs. No class, object or method name comes from a pack.
	public record ModInfo(boolean loaded,String version) {}
	private static class Modules {
		static final java.util.Map<String,ModInfo> DATA=java.util.Map.of(
				"mtr",read("mtr"),"msd",read("msd"),"jcm",read("jsblock"),
				"fangsu",read("fangsu"),"magic",read("jme"));
		static ModInfo read(String id) {
			try {
				Class<?> loader=Class.forName("net.minecraftforge.fml.ModList");
				Object list=loader.getMethod("get").invoke(null);
				var container=(java.util.Optional<?>)loader.getMethod("getModContainerById",String.class).invoke(list,id);
				if (container.isPresent()) {
					Object info=Class.forName("net.minecraftforge.fml.ModContainer").getMethod("getModInfo").invoke(container.get());
					return new ModInfo(true,Class.forName("net.minecraftforge.forgespi.language.IModInfo").getMethod("getVersion").invoke(info).toString());
				}
			} catch (ReflectiveOperationException | LinkageError ignored) {}
			try {
				Class<?> loader=Class.forName("net.fabricmc.loader.api.FabricLoader");
				Object list=loader.getMethod("getInstance").invoke(null);
				var container=(java.util.Optional<?>)loader.getMethod("getModContainer",String.class).invoke(list,id);
				if (container.isPresent()) {
					Object info=Class.forName("net.fabricmc.loader.api.ModContainer").getMethod("getMetadata").invoke(container.get());
					Object version=Class.forName("net.fabricmc.loader.api.metadata.ModMetadata").getMethod("getVersion").invoke(info);
					return new ModInfo(true,(String)Class.forName("net.fabricmc.loader.api.Version").getMethod("getFriendlyString").invoke(version));
				}
			} catch (ReflectiveOperationException | LinkageError ignored) {}
			return new ModInfo(false,"");
		}
	}
	static java.util.Map<String,ModInfo> modules() { return Modules.DATA; }

	public MultimediaScript(String id,InputStream in) throws IOException {
		if (!validId(id) && !routeId(id)) throw new IOException("Invalid script path");
		this.id=id;
		byte[] bytes=in.readNBytes(32769);
		if (bytes.length>32768) throw new IOException("Script exceeds 32 KiB");
		try { hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
		catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
		source=new String(bytes,StandardCharsets.UTF_8);
		String problem=null;
		try { new Parser(source).parse(commands); }
		catch (IllegalArgumentException e) { problem=e.getMessage(); commands.clear(); }
		error=problem;
	}
	public String error() { return trusted ? null : error; }
	public boolean trusted() { return trusted; }

	public Picture render(Trip trip,long elapsed,boolean allowHost) throws Exception {
		var canvas=new Canvas(trip,elapsed,routeId(id));
		try {
			if (allowHost && trusted) TrustedScript.render(this,canvas,trip);
			else {
				if (error!=null) throw new IllegalArgumentException(error);
				for (var cmd:commands) cmd.draw(canvas);
			}
			return new Picture(canvas.image,canvas.animate);
		} finally { canvas.g.dispose(); }
	}

	public static final class Canvas {
		private final BufferedImage image;
		private final Graphics2D g;
		private final Trip trip;
		private final long elapsed;
		private int count;
		private boolean animate;

		Canvas(Trip trip,long elapsed,boolean wide) {
			image=new BufferedImage(wide ? 1440 : 640,wide ? 160 : 360,BufferedImage.TYPE_INT_ARGB);
			g=image.createGraphics();
			this.trip=trip;
			this.elapsed=Math.max(0,elapsed);
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
		}
		public int tween(int from,int to,int ms) {
			int duration=Math.max(1,Math.min(10000,ms));
			animate|=elapsed<duration;
			double t=1-Math.min(1,(double)elapsed/duration);
			return (int)Math.round(to+(from-(double)to)*t*t);
		}
		private void ink(String color) {
			if (++count>64 || color==null || color.length()!=7 && color.length()!=9 || !color.startsWith("#"))
				throw new IllegalArgumentException("Expected #RRGGBB or #AARRGGBB, max 64 draws");
			g.setColor(new Color(Integer.parseUnsignedInt(color.substring(1),16),color.length()==9));
		}
		public void rect(int x,int y,int w,int h,String color) {
			ink(color);
			g.fillRect(x,y,w,h);
		}
		public void circle(int x,int y,int radius,String color) {
			ink(color);
			int r=Math.max(0,Math.min(radius,640));
			g.fillOval(x-r,y-r,2*r,2*r);
		}
		public void stops(int x,int y,int width,int size,String color) {
			ink(color);
			if (trip.stops.isEmpty() || width<1 || width>1440) return;
			Color labels=g.getColor();
			Color line=new Color(Integer.parseUnsignedInt(trip.color.substring(1),16));
			int n=Math.min(24,trip.stops.size());
			int start=Math.max(0,Math.min(trip.stopIndex-n/2,trip.stops.size()-n));
			int gap=width/Math.max(1,n-1);
			g.setFont(new Font(Font.SANS_SERIF,Font.BOLD,Math.max(8,Math.min(22,size))));
			g.setColor(line);
			g.fillRect(x,y-3,width,6);
			for (int i=0;i<n;i++) {
				int px=x+i*width/Math.max(1,n-1);
				boolean active=i+start==trip.stopIndex;
				int radius=active ? 10 : 7;
				g.setColor(labels);
				g.fillOval(px-radius,y-radius,2*radius,2*radius);
				g.setColor(active ? line : new Color(0x1c2b3a));
				g.fillOval(px-radius+3,y-radius+3,2*radius-6,2*radius-6);
				String label=trip.stops.get(start+i);
				if (label.length()>96) label=label.substring(0,96);
				int w=g.getFontMetrics().stringWidth(label);
				double scale=Math.min(1,(double)(2*gap-8)/Math.max(1,w));
				if (scale<=0) continue;
				var saved=g.getTransform();
				g.translate(px,y+(i%2==0 ? -16 : 31));
				g.scale(scale,1);
				g.setColor(labels);
				g.drawString(label,-w/2,0);
				g.setTransform(saved);
			}
		}
		public void text(String value,int x,int y,int size,String color) {
			ink(color);
			if (value==null || value.isBlank()) return;
			if (value.length()>128) value=value.substring(0,128);
			g.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,Math.max(8,Math.min(96,size))));
			double width=g.getFontMetrics().stringWidth(value);
			if (width>image.getWidth()-x-8 && x>=0 && x<image.getWidth()-8) {
				var saved=g.getTransform();
				g.translate(x,y);
				g.scale((image.getWidth()-x-8)/width,1);
				g.drawString(value,0,0);
				g.setTransform(saved);
			} else g.drawString(value,x,y);
		}
	}

	private interface Command { void draw(Canvas c); }
	private interface NumberArg { int get(Canvas c); }

	private static final class Parser {
		private final StreamTokenizer in;
		private int count;
		Parser(String source) {
			in=new StreamTokenizer(new StringReader(source));
			in.resetSyntax();
			in.whitespaceChars(0,32);
			in.wordChars('a','z');
			in.wordChars('A','Z');
			in.wordChars('0','9');
			in.wordChars('_','_');
			in.quoteChar('"');
			in.quoteChar(39);
			in.slashSlashComments(true);
			in.slashStarComments(true);
		}
		private IllegalArgumentException invalid() {
			return new IllegalArgumentException("Unsupported syntax at line "+in.lineno());
		}
		private boolean take(String value) throws IOException {
			int token=in.nextToken();
			if (token==StreamTokenizer.TT_WORD ? value.equals(in.sval) : value.length()==1 && token==value.charAt(0)) return true;
			in.pushBack();
			return false;
		}
		private void need(String value) throws IOException { if (!take(value)) throw invalid(); }
		private String word() throws IOException {
			if (in.nextToken()!=StreamTokenizer.TT_WORD) throw invalid();
			return in.sval;
		}
		void parse(List<Command> output) throws IOException {
			need("function"); need("render"); need("("); need("screen"); need(","); need("trip"); need(")");
			block(output,0);
			if (in.nextToken()!=StreamTokenizer.TT_EOF || output.isEmpty()) throw invalid();
		}
		private void block(List<Command> out,int depth) throws IOException {
			need("{");
			while (!take("}")) {
				if (++count>64 || depth>4) throw invalid();
				if (take("if")) {
					need("("); boolean invert=take("!");
					java.util.function.Predicate<Trip> test;
					if (take("mods")) {
						var info=module("loaded");
						test=t->info.loaded();
					} else {
						need("trip"); need(".");
						test=switch(word()) {
							case "doorsOpen" -> Trip::doorsOpen;
							case "terminating" -> Trip::terminating;
							case "nextStop" -> t->!t.nextStop.isEmpty();
							default -> throw invalid();
						};
					}
					need(")");
					List<Command> yes=new ArrayList<>(),no=new ArrayList<>();
					block(yes,depth+1);
					if (take("else")) block(no,depth+1);
					out.add(c->{ for (var cmd:test.test(c.trip)!=invert ? yes : no) cmd.draw(c); });
				} else {
					need("screen"); need(".");
					String method=word();
					need("(");
					var value=method.equals("text") ? string() : null;
					if (value!=null) need(",");
					var x=number(); need(","); var y=number(); need(","); var a=number(); need(",");
					var b=method.equals("rect") || method.equals("stops") ? number() : null;
					if (b!=null) need(",");
					var color=string(); need(")"); take(";");
					out.add(switch(method) {
						case "stops" -> c->c.stops(x.get(c),y.get(c),a.get(c),b.get(c),color.apply(c.trip));
						case "rect" -> c->c.rect(x.get(c),y.get(c),a.get(c),b.get(c),color.apply(c.trip));
						case "circle" -> c->c.circle(x.get(c),y.get(c),a.get(c),color.apply(c.trip));
						case "text" -> c->c.text(value.apply(c.trip),x.get(c),y.get(c),a.get(c),color.apply(c.trip));
						default -> throw invalid();
					});
				}
			}
		}
		private int integer() throws IOException {
			int sign=take("-") ? -1 : 1;
			String value=word();
			if (value.length()>5) throw invalid();
			return sign*Integer.parseInt(value);
		}
		private NumberArg number() throws IOException {
			if (!take("screen")) {
				int n=integer();
				return c->n;
			}
			need("."); need("tween"); need("(");
			int a=integer(); need(","); int b=integer(); need(","); int ms=integer(); need(")");
			return c->c.tween(a,b,ms);
		}
		private ModInfo module(String field) throws IOException {
			need(".");
			ModInfo info=modules().get(word());
			if (info==null) throw invalid();
			need("."); need(field);
			return info;
		}
		private Function<Trip,String> string() throws IOException {
			if (take("mods")) {
				String version=module("version").version();
				return t->version;
			}
			if (take("trip")) {
				need(".");
				return switch(word()) {
					case "route" -> Trip::route;
					case "destination" -> Trip::destination;
					case "station" -> Trip::station;
					case "nextStop" -> Trip::nextStop;
					case "followingStop" -> Trip::followingStop;
					case "color" -> Trip::color;
					default -> throw invalid();
				};
			}
			int token=in.nextToken();
			if (token!='"' && token!=39) throw invalid();
			String text=in.sval;
			if (text.length()>128) throw invalid();
			return t->text;
		}
	}
}
