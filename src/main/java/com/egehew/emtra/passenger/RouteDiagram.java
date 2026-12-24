package com.egehew.emtra.passenger;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.Path2D;
import java.io.IOException;
import java.io.InputStream;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.*;

/** Geometry in display coordinates. Stations align columns. Only a shared platform joins the paths. */
public final class RouteDiagram {
	public record Transfer(int color,String number) {}
	public record Stop(long stationId,long platformId,String name,List<Transfer> changes) {
		private boolean samePlatform(Stop other) {
			return known(platformId) && platformId==other.platformId;
		}
	}

	private static boolean known(long id) { return id!=0 && id!=-1; }
	public record Line(String number, int rgb, List<Stop> stops, int current, boolean returning) {
		public Line(String number,int rgb,List<Stop> stops,int current) {
			this(number,rgb,stops,current,false);
		}

		String key() { return number.strip().toUpperCase(Locale.ROOT); }
	}

	static final int WIDTH=2304, HEIGHT=256;
	public static final Color DEFAULT_PAPER=new Color(0xd9d9d9);

	// Fallback for older vehicle packs without LINEDEST atlas coordinates.
	// MTR applies interior shading to the in-world panel after drawing the ink.
	public static Color paperColor(InputStream input) throws IOException {
		BufferedImage texture=ImageIO.read(input);
		if (texture==null) return DEFAULT_PAPER;
		Color sample=new Color(texture.getRGB(texture.getWidth()/2,texture.getHeight()/2),true);
		if (sample.getAlpha()==0) return DEFAULT_PAPER;
		int r=sample.getRed(),g=sample.getGreen(),b=sample.getBlue();
		int peak=Math.max(r,Math.max(g,b));
		if (peak<=217) return new Color(r,g,b);
		return new Color(Math.round(r*217f/peak),Math.round(g*217f/peak),Math.round(b*217f/peak));
	}

	private static volatile Font typeface=new Font(Font.SANS_SERIF,Font.BOLD,1);

	public static void loadFont(InputStream stream) {
		try {
			typeface=Font.createFont(Font.TRUETYPE_FONT,stream);
		} catch (IOException | FontFormatException ignored) {
			typeface=new Font(Font.SANS_SERIF,Font.BOLD,1);
		}
	}

	// Opposite directions of one service often use different platforms at every station.
	// This test only collapses the complete reverse path. Junctions still require a platform ID.
	public static boolean opposite(Line first,Line second) {
		int n=first.stops.size();
		if (n<2 || second.stops.size()!=n || first.key().isEmpty() || !first.key().equals(second.key())) return false;
		for (int i=0;i<n;i++) {
			Stop a=first.stops.get(i), b=second.stops.get(n-1-i);
			if (!a.samePlatform(b) && !(known(a.stationId) && a.stationId==b.stationId)) return false;
		}
		// Palindromic station sequences alone do not identify an opposite direction.
		for (int i=0;i<n;i++) {
			Stop a=first.stops.get(i), b=second.stops.get(i);
			if (known(a.stationId) && known(b.stationId) && a.stationId!=b.stationId) return true;
		}
		return false;
	}

	private static List<Line> group(List<Line> routes,Line active) {
		Map<String,List<Line>> groups=new LinkedHashMap<>();
		outer: for (Line route:routes) {
			if (route.stops.isEmpty()) continue;
			List<Line> branches=groups.computeIfAbsent(route.key(),k->new ArrayList<>());
			for (int j=0;j<branches.size();j++) {
				Line first=branches.get(j);
				int n=first.stops.size();
				if (route.stops.size()!=n) continue;
				boolean same=true, reversed=true;
				for (int i=0;i<n && (same || reversed);i++) {
					Stop stop=route.stops.get(i);
					same &= stop.samePlatform(first.stops.get(i));
					reversed &= stop.samePlatform(first.stops.get(n-1-i));
				}
				if (!same && !reversed && !opposite(first,route)) continue;
				if (route==active) branches.set(j,route);
				else if (route.current>=0 && first!=active) branches.set(j,new Line(first.number,first.rgb,first.stops,
						same ? route.current : n-1-route.current,!same));
				continue outer;
			}
			branches.add(route);
		}
		return groups.values().stream().flatMap(List::stream).toList();
	}

	// A platform without a station can still be a junction. Keep its ID in a separate namespace.
	private record Site(long station,long fallbackPlatform) {}
	private record Anchor(Site site,int occurrence) {}
	private record Node(Anchor anchor,long platform,int unassignedRow) {}
	private record Row(List<Node> nodes,boolean backwards) {}
	private record Point(int x, int y, Stop stop, boolean current) {}
	private record Edge(Node from,Node to) {}

	private static List<Row> align(List<Line> lines,Map<Anchor,Integer> columns) {
		List<Row> rows=new ArrayList<>();
		for (Line line:lines) {
			Map<Site,Integer> seen=new HashMap<>();
			List<Anchor> row=new ArrayList<>();
			for (Stop stop:line.stops) {
				Site site=known(stop.stationId) ? new Site(stop.stationId,0) : new Site(0,stop.platformId);
				row.add(new Anchor(site,seen.merge(site,1,Integer::sum)));
			}
			int first = -1, last = -1;
			for (Anchor n : row) {
				int index = columns.getOrDefault(n,-1);
				if (index >= 0) {
					if (first < 0) first = index;
					last = index;
				}
			}
			boolean backwards=first>last;
			if (backwards) Collections.reverse(row);
			List<Node> nodes=new ArrayList<>();
			int cursor = 0, lastAnchor = -1;
			for (int i = 0; i < row.size(); i++) {
				Anchor n = row.get(i);
				int existing = columns.getOrDefault(n,-1);
				if (existing >= 0 && existing <= lastAnchor) {
					// Conflicting stop order would create a cycle. Keep a separate occurrence.
					n = new Anchor(n.site, -10000 * (rows.size()+1) - i);
					row.set(i, n);
					existing = -1;
				}
				if (existing >= 0) {
					// Push the junction and all subsequent columns right to fit a longer feeder.
					if (existing < cursor) {
						int anchor = existing, gap = cursor - existing;
						for (Anchor other : columns.keySet()) {
							if (columns.get(other)>=anchor && !row.subList(0,i).contains(other))
								columns.put(other,columns.get(other)+gap);
						}
					}
					lastAnchor = Math.max(cursor,existing);
				}
				columns.put(n,Math.max(cursor,existing));
				cursor = columns.get(n)+1;
				long platform=line.stops.get(backwards ? row.size()-1-i : i).platformId;
				// MTR uses zero for a missing platform. It must not join unrelated routes.
				nodes.add(new Node(n,platform,known(platform) ? 0 : rows.size()+1));
			}
			rows.add(new Row(nodes,backwards));
		}
		return rows;
	}

	private static Map<Node,Integer> platformHeights(List<Row> rows) {
		Map<Anchor,Map<Node,IntSummaryStatistics>> sites=new HashMap<>();
		for (int i=0;i<rows.size();i++) {
			for (Node node:rows.get(i).nodes) {
				sites.computeIfAbsent(node.anchor,k->new LinkedHashMap<>())
						.computeIfAbsent(node,k->new IntSummaryStatistics()).accept(i);
			}
		}
		Map<Node,Integer> heights=new HashMap<>();
		for (var platforms:sites.values()) {
			// If the two outer routes share a platform, their midpoint may be occupied by
			// a third route. Allocate adjacent lanes for each distinct platform in that case.
			int first=rows.size(),last=-1,visits=0;
			for (var stats:platforms.values()) {
				first=Math.min(first,stats.getMin());
				last=Math.max(last,stats.getMax());
				visits+=stats.getCount();
			}
			int order=0;
			for (var entry:platforms.entrySet()) {
				var stats=entry.getValue();
				int y;
				if (platforms.size()==1) y=(lane(first,rows.size())+lane(last,rows.size()))/2;
				else if (platforms.size()==visits) y=lane(stats.getMin(),rows.size());
				else {
					int top=lane(first,rows.size()),bottom=lane(last,rows.size());
					y=top+order*(bottom-top)/(platforms.size()-1);
				}
				heights.put(entry.getKey(),y);
				order++;
			}
		}
		return heights;
	}

	private static Paint fitPaper(Paint paint,int width) {
		return paint instanceof TexturePaint tile ? new TexturePaint(tile.getImage(),new Rectangle(0,0,width,HEIGHT)) : paint;
	}

	/** Rasterize once at the same aspect ratio and resolution as generated maps. */
	public static BufferedImage custom(BufferedImage png,PassengerSettings.Sizing sizing,Paint paper) {
		return custom(png,sizing,paper,WIDTH);
	}

	public static BufferedImage custom(BufferedImage png,PassengerSettings.Sizing sizing,Paint paper,int width) {
		if (png==null) return null;
		var result=new BufferedImage(width,HEIGHT,BufferedImage.TYPE_INT_ARGB);
		Graphics2D g=result.createGraphics();
		g.setPaint(fitPaper(paper,width));
		g.fillRect(0,0,width,HEIGHT);
		int w=width,h=HEIGHT;
		if (sizing!=PassengerSettings.Sizing.STRETCH) {
			double x=(double)width/png.getWidth(), y=(double)HEIGHT/png.getHeight();
			double scale=sizing==PassengerSettings.Sizing.FIT ? Math.min(x,y) : Math.max(x,y);
			w=Math.max(1,(int)Math.round(png.getWidth()*scale));
			h=Math.max(1,(int)Math.round(png.getHeight()*scale));
		}
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(png,(width-w)/2,(HEIGHT-h)/2,w,h,null);
		g.dispose();
		return result;
	}

	public static BufferedImage draw(List<Line> lines, PassengerSettings s) {
		return draw(lines,s,null);
	}

	public static BufferedImage draw(List<Line> lines,PassengerSettings s,Line active) {
		return draw(lines,s,active,DEFAULT_PAPER);
	}

	public static BufferedImage draw(List<Line> lines,PassengerSettings s,Line active,Paint paper) {
		return draw(lines,s,active,paper,WIDTH);
	}

	public static BufferedImage draw(List<Line> lines,PassengerSettings s,Line active,Paint paper,int width) {
		lines=group(lines,active);
		BufferedImage image = new BufferedImage(width, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		Paint background=s.digital ? new Color(0xf2faff) : fitPaper(paper,width);
		g.setPaint(background);
		g.fillRect(0, 0, width, HEIGHT);
		Map<Anchor,Integer> columns = new HashMap<>();
		List<Row> rows = align(lines, columns);
		Map<Node,Integer> heights=platformHeights(rows);
		Map<Node, Point> points = new LinkedHashMap<>();
		Set<Node> shared=new HashSet<>();
		Map<Edge,List<Integer>> segments=new LinkedHashMap<>();
		int count = rows.size();
		if (columns.isEmpty()) { g.dispose(); return image; }
		int margin = Math.min(width/3,s.badges ? 205 : 100);
		// Pack each independent branch into its own lane, sharing the horizontal axis.
		int length = Collections.max(columns.values());
		boolean alternate=count==1 && s.alternating;
		int spacing = Math.min(2*margin-10-(s.badges ? 105 : 0), (alternate ? 2 : 1)*(width - margin*2) / Math.max(1, length));
		double dx = (width - margin*2.0) / Math.max(1, length);
		for (int r=0; r<count; r++) {
			Line line = lines.get(r);
			List<Node> row = rows.get(r).nodes;
			if (row.isEmpty()) continue;
			int color = line.rgb;
			int base = lane(r, count);
			if (s.badges && (r==0 || !line.key().equals(lines.get(r-1).key()))) {
				int end=r;
				while (end+1<count && lines.get(end+1).key().equals(line.key())) end++;
				g.setColor(new Color(color));
				int center=(base+lane(end,count))/2;
				int bx=s.reverse ? width-74 : 74;
				int radius=switch (count) { case 1 -> 50; case 2 -> 43; case 3 -> 35; default -> 24; };
				int halfWidth=s.roundBadge ? radius : Math.min(63,radius+20);
				int halfHeight=s.roundBadge ? radius : Math.min(radius-2,32);
				g.fillRoundRect(bx-halfWidth,center-halfHeight,2*halfWidth,2*halfHeight,2*halfHeight,2*halfHeight);
				int size=Math.min(44,radius);
				text(g,line.number.strip(),bx,center+size*35/100,2*halfWidth-14,size,Color.WHITE,false);
			}
			boolean backwards = rows.get(r).backwards;
			for (int i=0; i<row.size(); i++) {
				Node node = row.get(i);
				int index = backwards ? row.size()-1-i : i;
				int x = margin + (int)Math.round(columns.get(node.anchor)*dx);
				if (s.reverse) x = width-x;
				Point p = new Point(x,heights.get(node),line.stops.get(index),index == line.current);
				if (points.putIfAbsent(node,p)!=null) {
					shared.add(node);
					if (p.current) points.put(node,p);
				}
				if (i>0) {
					int edge=backwards ? index+1 : index;
					boolean passed=line.returning ? edge>line.current : edge<=line.current;
					int ink=s.digital && s.progress && line.current>=0 && passed ? 0xb8baba : color;
					segments.computeIfAbsent(new Edge(row.get(i-1),node),k->new ArrayList<>()).add(ink);
				}
			}
		}
		for (var segment:segments.entrySet()) {
			Edge edge=segment.getKey();
			drawSegment(g,points.get(edge.from),points.get(edge.to),shared.contains(edge.from),
					shared.contains(edge.to),segment.getValue(),count);
		}
		int stopIndex=0;
		for (var marker:points.entrySet()) {
			Point p=marker.getValue();
			boolean above = count>1 ? p.y<=128 : alternate ? stopIndex%2==0 : s.labelsAbove;
			stopIndex++;
			int radius = count>2 ? 8 : count==2 ? 13 : 17;
			boolean current=s.digital && s.progress && p.current;
			if (current) {
				g.setColor(new Color(0xffb51b));
				g.fillOval(p.x-radius-6,p.y-radius-6,2*radius+12,2*radius+12);
			}
			g.setColor(Color.BLACK);
			g.fillOval(p.x-radius,p.y-radius,2*radius,2*radius);
			g.setPaint(s.digital ? Color.WHITE : background);
			int inside=radius-(count==1 ? 5 : 3);
			g.fillOval(p.x-inside,p.y-inside,2*inside,2*inside);
			int font=Math.min(count>2 ? 17 : count==2 ? 32 : 42,(count>2 ? 15 : count==2 ? 26 : 31)*s.font/100);
			String name = p.stop.name;
			int split = name.lastIndexOf(' ',name.length()/2+3);
			g.setFont(typeface.deriveFont((float)font));
			int limit=spacing-(current ? 16 : 6);
			boolean byBadge=s.badges && (s.reverse ? width-p.x : p.x)==margin;
			// Reserve the edge of the badge even for a long terminal name or a highlighted stop.
			int free=margin-(s.roundBadge ? 132 : 146);
			if (byBadge) limit=Math.min(limit,free+limit/2);
			boolean two=count<=2 && split>0 && g.getFontMetrics().stringWidth(name)>limit;
			if (two) font=Math.min(font,count==2 ? 19 : 35);
			// Keep shared labels outside both curves at a two-line junction.
			int labelBase=count==2 && shared.contains(marker.getKey()) ? lane(0,count) : p.y;
			int y=labelBase+(above ? -radius-12 : radius+font+5);
			if (two && above) y-=font;
			y=Math.max(font+2,Math.min(y,241-font/3-(two ? font : 0)));
			Color ink=current ? Color.WHITE : Color.BLACK;
			String top=two ? name.substring(0,split) : name, bottom=two ? name.substring(split+1) : "";
			int x=p.x;
			if (byBadge) {
				g.setFont(typeface.deriveFont((float)font));
				var metrics=g.getFontMetrics();
				int w=Math.min(limit,Math.max(metrics.stringWidth(top),metrics.stringWidth(bottom)));
				x+=(s.reverse ? -1 : 1)*Math.max(0,w/2-free);
			}
			text(g,top,x,y,limit,font,ink,current);
			if (two) text(g,bottom,x,y+font,limit,font,ink,current);
			if (s.transfers && !p.stop.changes.isEmpty()) {
				int n=Math.min(4,p.stop.changes.size());
				int pitch=Math.min(count==1 ? 38 : count==2 ? 32 : 20,Math.max(0,(int)dx-4)/n);
				int d=pitch-3;
				int cy=p.y+(above ? 1 : -1)*(radius+(count>2 ? 3 : 8)+d/2);
				for (int j=0; j<n && d>=9; j++) {
					Transfer change=p.stop.changes.get(j);
					Color color=new Color(change.color);
					int cx=p.x+(2*j-n+1)*pitch/2;
					g.setColor(color);
					g.fillOval(cx-d/2,cy-d/2,d,d);
					boolean light=color.getRed()*299+color.getGreen()*587+color.getBlue()*114>150000;
					int size=d*53/100;
					text(g,change.number,cx,cy+size*35/100,d-4,size,light ? Color.BLACK : Color.WHITE,false);
				}
			}
		}
		g.dispose();
		return image;
	}

	private static void drawSegment(Graphics2D g,Point from,Point to,boolean sharedFrom,boolean sharedTo,
			List<Integer> colors,int count) {
		double bend=Math.min(64,Math.abs(to.x-from.x)*0.5)*Math.signum(to.x-from.x);
		double mid=(from.x+to.x)*0.5;
		// Bend at the shared platform so the two approaches stay separate right up to the ring.
		if (sharedFrom!=sharedTo) mid=sharedFrom ? from.x+bend : to.x-bend;
		float width=(count>2 ? 9f : count==2 ? 15f : 19f)/colors.size();
		g.setStroke(new BasicStroke(width,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
		// Shared track gets touching stripes instead of the last route painting over every other color.
		for (int i=0;i<colors.size();i++) {
			double offset=(i-(colors.size()-1)*0.5)*width;
			Path2D path=new Path2D.Double();
			path.moveTo(from.x,from.y+offset);
			path.lineTo(mid-bend,from.y+offset);
			path.curveTo(mid,from.y+offset,mid,to.y+offset,mid+bend,to.y+offset);
			path.lineTo(to.x,to.y+offset);
			g.setColor(new Color(colors.get(i)));
			g.draw(path);
		}
	}

	private static int lane(int row, int count) {
		return count == 1 ? 128 : count == 2 ? 75+row*106 : 44+row*156/(count-1);
	}

	private static void text(Graphics2D g, String value, int x, int y, int width, int size, Color color,boolean highlight) {
		if (width<=0 || value.isBlank()) return;
		g.setColor(color);
		g.setFont(typeface.deriveFont((float)size));
		int w = Math.max(1,g.getFontMetrics().stringWidth(value));
		if (highlight) {
			int box=Math.min(w,width)+12;
			g.setColor(Color.BLACK);
			g.fillRect(x-box/2,y-size,box,size+size/3);
			g.setColor(color);
		}
		var transform = g.getTransform();
		g.translate(x,y);
		g.scale(Math.min(1,width/(double)w),1);
		g.drawString(value,-w/2,0);
		g.setTransform(transform);
	}
}
