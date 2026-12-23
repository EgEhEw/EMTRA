package com.egehew.emtra.passenger;

import org.mtr.libraries.com.google.gson.*;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Orthographic view of the Blockbench group containing a physical display frame. */
public final class CabinPreview {
	private static final int W=896,H=504;
	public static final double SCREEN_SCALE=4.0/7;
	private static final String[] SIDES={"north","south","east","west","up","down"};
	// TL, TR, BL. Bits select the upper X, Y and Z coordinates respectively.
	private static final int[][] CORNERS={{3,2,1},{6,7,4},{7,3,5},{2,6,0},{2,3,6},{4,5,0}};
	private record Point(double x,double y,double z) {
		Point minus(Point p) { return new Point(x-p.x,y-p.y,z-p.z); }
		double dot(Point p) { return x*p.x+y*p.y+z*p.z; }
		Point times(double n) { return new Point(x*n,y*n,z*n); }
		Point unit() { return times(1/Math.sqrt(dot(this))); }
		Point cross(Point p) { return new Point(y*p.z-z*p.y,z*p.x-x*p.z,x*p.y-y*p.x); }
		static Point read(JsonArray a) { return new Point(a.get(0).getAsDouble(),a.get(1).getAsDouble(),a.get(2).getAsDouble()); }
	}
	private final Point center,right,down,normal;
	private final BufferedImage image=new BufferedImage(W,H,BufferedImage.TYPE_INT_ARGB);
	private final int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
	private final float[] depth=new float[W*H];
	private final BufferedImage atlas;
	private final double uScale,vScale;

	private CabinPreview(JsonArray corners,BufferedImage atlas,JsonObject resolution) {
		this.atlas=atlas;
		uScale=(double)atlas.getWidth()/resolution.get("width").getAsInt();
		vScale=(double)atlas.getHeight()/resolution.get("height").getAsInt();
		Point tl=Point.read(corners.get(0).getAsJsonArray()),br=Point.read(corners.get(2).getAsJsonArray());
		center=tl.minus(br.times(-1)).times(.5);
		Point x=Point.read(corners.get(1).getAsJsonArray()).minus(tl);
		Point y=Point.read(corners.get(3).getAsJsonArray()).minus(tl);
		right=x.times(SCREEN_SCALE*W/x.dot(x));
		down=y.times(SCREEN_SCALE*H/y.dot(y));
		normal=y.cross(x).unit();
		Arrays.fill(depth,Float.NEGATIVE_INFINITY);
		Arrays.fill(pixels,0xff24272c);
	}

	public static Map<String,BufferedImage> render(JsonObject manifest,InputStream model,BufferedImage atlas) {
		var root=JsonParser.parseReader(new InputStreamReader(model,StandardCharsets.UTF_8)).getAsJsonObject();
		Map<String,JsonObject> cubes=new HashMap<>();
		for (var entry:root.getAsJsonArray("elements")) {
			var cube=entry.getAsJsonObject();
			if (cube.has("faces") && cube.has("from") && cube.has("to") && (!cube.has("export") || cube.get("export").getAsBoolean()))
				cubes.put(cube.get("uuid").getAsString(),cube);
		}
		Map<String,BufferedImage> images=new HashMap<>();
		for (var group:root.getAsJsonArray("outliner")) {
			if (!group.isJsonObject()) continue;
			Set<String> members=new LinkedHashSet<>();
			collect(group,members);
			for (var item:manifest.getAsJsonArray("surfaces")) {
				var face=item.getAsJsonObject();
				if (!face.get("kind").getAsString().equals("PINFO") || !face.has("frameUuid")
						|| !members.contains(face.get("frameUuid").getAsString())) continue;
				var view=new CabinPreview(face.getAsJsonArray("cornersTL_TR_BR_BL"),atlas,root.getAsJsonObject("resolution"));
				for (String id:members) if (cubes.containsKey(id)) view.cube(cubes.get(id));
				images.put(face.get("id").getAsString(),view.image);
			}
		}
		return images;
	}

	private static void collect(JsonElement node,Set<String> ids) {
		if (node.isJsonPrimitive()) ids.add(node.getAsString());
		else if (node.isJsonObject() && node.getAsJsonObject().has("children"))
			for (var child:node.getAsJsonObject().getAsJsonArray("children")) collect(child,ids);
	}

	private void cube(JsonObject cube) {
		var from=cube.getAsJsonArray("from");
		var to=cube.getAsJsonArray("to");
		var angles=cube.getAsJsonArray("rotation");
		var origin=cube.getAsJsonArray("origin");
		double extra=cube.has("inflate") ? cube.get("inflate").getAsDouble() : 0;
		Point[] points=new Point[8];
		for (int i=0;i<8;i++) {
			double[] p=new double[3];
			for (int d=0;d<3;d++) p[d]=(i&(1<<d))==0 ? from.get(d).getAsDouble()-extra : to.get(d).getAsDouble()+extra;
			if (angles!=null && origin!=null) for (int d=0;d<3;d++) {
				double a=Math.toRadians(angles.get(d).getAsDouble());
				if (a==0) continue;
				int j=(d+1)%3,k=(d+2)%3;
				double x=p[j]-origin.get(j).getAsDouble(),y=p[k]-origin.get(k).getAsDouble();
				p[j]=origin.get(j).getAsDouble()+x*Math.cos(a)-y*Math.sin(a);
				p[k]=origin.get(k).getAsDouble()+x*Math.sin(a)+y*Math.cos(a);
			}
			Point delta=new Point(p[0],p[1],p[2]).minus(center);
			points[i]=new Point(W*.5+right.dot(delta),H*.5+down.dot(delta),normal.dot(delta));
		}
		for (int i=0;i<SIDES.length;i++) {
			var side=cube.getAsJsonObject("faces").getAsJsonObject(SIDES[i]);
			if (side==null || !side.has("texture") || side.get("texture").isJsonNull()) continue;
			int[] c=CORNERS[i];
			quad(points[c[0]],points[c[1]],points[c[2]],side);
		}
	}

	private void quad(Point a,Point b,Point c,JsonObject side) {
		Point x=b.minus(a),y=c.minus(a);
		double det=x.x*y.y-x.y*y.x;
		if (det<=1e-6) return;
		int x0=Math.max(0,(int)Math.floor(a.x+Math.min(0,x.x)+Math.min(0,y.x)));
		int x1=Math.min(W,(int)Math.ceil(a.x+Math.max(0,x.x)+Math.max(0,y.x)));
		int y0=Math.max(0,(int)Math.floor(a.y+Math.min(0,x.y)+Math.min(0,y.y)));
		int y1=Math.min(H,(int)Math.ceil(a.y+Math.max(0,x.y)+Math.max(0,y.y)));
		if (x1<=x0 || y1<=y0) return;
		var uv=side.getAsJsonArray("uv");
		double u0=uv.get(0).getAsDouble()*uScale,v0=uv.get(1).getAsDouble()*vScale;
		double du=uv.get(2).getAsDouble()*uScale-u0,dv=uv.get(3).getAsDouble()*vScale-v0;
		int rotation=side.has("rotation") ? Math.floorMod(side.get("rotation").getAsInt()/90,4) : 0;
		for (int j=y0;j<y1;j++) for (int i=x0;i<x1;i++) {
			double dx=i+.5-a.x,dy=j+.5-a.y;
			double u=(dx*y.y-dy*y.x)/det,v=(dy*x.x-dx*x.y)/det;
			if (u<0 || v<0 || u>1 || v>1) continue;
			float z=(float)(a.z+u*x.z+v*y.z);
			int index=j*W+i;
			if (z<depth[index] || z>5) continue;
			for (int k=0;k<rotation;k++) { double old=u; u=v; v=1-old; }
			int sx=(int)(u0+du*u),sy=(int)(v0+dv*v);
			if (sx<0 || sy<0 || sx>=atlas.getWidth() || sy>=atlas.getHeight()) continue;
			int rgb=atlas.getRGB(sx,sy);
			if ((rgb>>>24)<128) continue;
			pixels[index]=rgb;
			depth[index]=z;
		}
	}
}
