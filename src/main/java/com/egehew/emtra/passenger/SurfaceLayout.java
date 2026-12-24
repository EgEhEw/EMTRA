package com.egehew.emtra.passenger;

import com.egehew.emtra.passenger.PassengerSettings.Sizing;
import org.mtr.libraries.com.google.gson.JsonElement;
import org.mtr.libraries.com.google.gson.JsonObject;

import java.util.*;

/** Manifest geometry, independent of whether a particular car has been rendered yet. */
public final class SurfaceLayout {
	public record Key(String texture,String group,String position) {}
	public record UV(float u1,float v1,float u2,float v2) {
		public static final UV FULL = new UV(0,0,1,1);

		// A mirrored atlas rectangle has u2 < u1. Keep that orientation for each band.
		public UV region(UV rect) {
			return new UV(u1+(u2-u1)*rect.u1,v1+(v2-v1)*rect.v1,
					u1+(u2-u1)*rect.u2,v1+(v2-v1)*rect.v2);
		}

		// Keep the image proportions and center the visible section in the frame.
		public static UV cover(int w,int h,int frameWidth,int frameHeight) {
			if (w<=0 || h<=0) return FULL;
			double ratio=((double)w/h)/((double)frameWidth/frameHeight);
			float x=(float)Math.max(0,(1-1/ratio)/2);
			float y=(float)Math.max(0,(1-ratio)/2);
			return new UV(x,y,1-x,1-y);
		}
	}
	// Bounds are relative to the frame. Source coordinates refer to the PNG or the vehicle atlas.
	public record Piece(UV bounds,UV source,boolean background) {
		private static Piece band(UV bounds,UV original) {
			return new Piece(bounds,original.region(bounds),true);
		}
	}

	public static List<Piece> posterLayout(int w,int h,int frameWidth,int frameHeight,UV original,Sizing sizing) {
		if (w<=0 || h<=0) return List.of(new Piece(UV.FULL,original,true));
		if (sizing==Sizing.CROP) return List.of(new Piece(UV.FULL,UV.cover(w,h,frameWidth,frameHeight),false));
		// The inverse of a centered crop gives the area occupied by the entire image.
		UV box=sizing==Sizing.FIT ? UV.cover(frameWidth,frameHeight,w,h) : UV.FULL;
		Piece image=new Piece(box,UV.FULL,false);
		// Partition the face instead of layering coplanar surfaces, to avoid depth flicker.
		if (box.u1>0) return List.of(image,Piece.band(new UV(0,0,box.u1,1),original),
				Piece.band(new UV(box.u2,0,1,1),original));
		if (box.v1>0) return List.of(image,Piece.band(new UV(0,0,1,box.v1),original),
				Piece.band(new UV(0,box.v2,1,1),original));
		return List.of(image);
	}

	public record Plane(float[] xyz,float tilt) {}

	public record Face(String id,String kind,int width,int height,float[] xyz,UV original) {
		private double edge(int a,int b) {
			return Math.hypot(Math.hypot(xyz[a]-xyz[b],xyz[a+1]-xyz[b+1]),xyz[a+2]-xyz[b+2]);
		}

		// Atlas dimensions may describe a different aspect ratio than the inclined mesh.
		public int routeWidth() {
			double horizontal=edge(0,3)+edge(6,9),vertical=edge(3,6)+edge(9,0);
			double ratio=vertical>0 && horizontal>0 ? horizontal/vertical : width/(double)Math.max(1,height);
			return (int)Math.max(256,Math.min(4096,Math.round(256*ratio)));
		}

		public float[] vertices(UV bounds) {
			if (UV.FULL.equals(bounds)) return xyz;
			float[] result=new float[12];
			// Interpolate in MTR vertex order (BL, BR, TR, TL), including flipped and sloped frames.
			for (int i=0;i<4;i++) {
				float x=i==0 || i==3 ? bounds.u1 : bounds.u2;
				float y=i<2 ? bounds.v2 : bounds.v1;
				for (int d=0;d<3;d++) {
					float top=xyz[9+d]+(xyz[6+d]-xyz[9+d])*x;
					float bottom=xyz[d]+(xyz[3+d]-xyz[d])*x;
					result[3*i+d]=top+(bottom-top)*y;
				}
			}
			return result;
		}

		// Move the transparent overlays along the face normal to prevent depth flicker on inclined displays.
		public float[] overlay(UV bounds,float distance) {
			float[] result=vertices(bounds);
			if (result==xyz) result=xyz.clone();
			float[] normal=new float[3];
			double length=0;
			for (int i=0;i<3;i++) {
				int j=(i+1)%3,k=(i+2)%3;
				normal[i]=(xyz[j+3]-xyz[j])*(xyz[k+9]-xyz[k])-(xyz[k+3]-xyz[k])*(xyz[j+9]-xyz[j]);
				length+=normal[i]*normal[i];
			}
			if (length>0) {
				float scale=(float)(distance/Math.sqrt(length));
				for (int i=0;i<12;i++) result[i]+=scale*normal[i%3];
			}
			return result;
		}

		// MTR takes an axis direction as the normal. Undo the panel tilt once
		// here, then restore it with the render matrix so the normal tilts too.
		public Plane paperPlane() {
			float dx=xyz[9]-xyz[0],dy=xyz[1]-xyz[10];
			if (dx==0 || dy<=0) return new Plane(xyz,0);
			float angle=(float)Math.atan2(dx,dy);
			double c=Math.cos(angle),s=Math.sin(angle);
			float[] flat=xyz.clone();
			for (int i=0;i<flat.length;i+=3) {
				flat[i]=(float)(c*xyz[i]+s*xyz[i+1]);
				flat[i+1]=(float)(c*xyz[i+1]-s*xyz[i]);
			}
			return new Plane(flat,angle);
		}

		public boolean poster() { return kind.equals("SFRAME"); }

		// Printed signs belong to the same interior layer as their frame, even
		// while empty or using a custom PNG. Only powered screens emit light.
		public boolean emissive(PassengerSettings settings) {
			return kind.equals("PINFO") || kind.equals("LINEDEST") && settings.digitalMap();
		}

		public boolean visible(PassengerSettings settings,boolean screensVisible) {
			return screensVisible || !emissive(settings);
		}
		public String key(String vehicle,int car) {
			return car+"/"+vehicle.toLowerCase(Locale.ROOT)+"/"+id;
		}
		public String label(int car) {
			return "Car "+(car+1)+"   "+id.replace("sframe_","").replace("pinfo_","").replace('_',' ')+"   "+width+" × "+height;
		}
	}
	public record Size(int width,int height) {
		@Override public String toString() { return width+" × "+height; }
	}
	public record Slot(String key,String label,int width,int height,String atlas,UV original,int car,String vehicle,String face) {
		public String position() {
			String name=face.replaceFirst("(?i)^pinfo_","");
			if (name.matches("[LlRr]_[0-9]+")) return (name.toUpperCase(Locale.ROOT).startsWith("L") ? "Left " : "Right ")+name.substring(2);
			// Keep the unique number visible even on narrow buttons.
			if (name.matches("(?i).*_pinfo_[0-9]+")) return "LCD "+name.substring(name.lastIndexOf('_')+1);
			if (name.matches("(?i).*_media_[0-9]+_[0-9]+")) return "Media "+name.substring(name.lastIndexOf('_')+1);
			return name.replace('_',' ');
		}
		public String screenName() { return "Car "+(car+1)+" / "+position(); }
		public Size size() { return new Size(width,height); }
	}

	public static Map<Size,List<Slot>> bySize(List<Slot> slots) {
		Map<Size,List<Slot>> groups=new LinkedHashMap<>();
		for (Slot slot:slots) groups.computeIfAbsent(slot.size(),k->new ArrayList<>()).add(slot);
		return groups;
	}

	public final Map<Key,List<Face>> parts=new HashMap<>();
	public final Map<String,List<Key>> vehicles=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

	public static SurfaceLayout parse(JsonObject root,int atlasWidth,int atlasHeight) {
		SurfaceLayout layout=new SurfaceLayout();
		if (root.get("version").getAsInt()!=1 || root.get("unitsPerBlock").getAsInt()!=16) return layout;
		String texture=root.get("texture").getAsString();
		Map<String,List<Face>> groups=new LinkedHashMap<>();
		for (JsonElement entry : root.getAsJsonArray("surfaces")) {
			JsonObject surface=entry.getAsJsonObject();
			String kind=surface.get("kind").getAsString();
			if (!kind.equals("LINEDEST") && !kind.equals("PINFO") && !kind.equals("SFRAME")) continue;
			String group=surface.has("group") ? surface.get("group").getAsString() : kind;
			float[] xyz=new float[12];
			var corners=surface.getAsJsonArray("cornersTL_TR_BR_BL");
			// MTR draws BL, BR, TR, TL. Blockbench X and Y are inverted by setModelPart.
			for (int i=0;i<12;i++) {
				float v=corners.get(3-i/3).getAsJsonArray().get(i%3).getAsFloat();
				if (!Float.isFinite(v)) throw new IllegalArgumentException("Non-finite vertex");
				xyz[i]=(i%3==2 ? v : -v)/16;
			}
			var size=surface.getAsJsonArray("sizePx");
			int w=size.get(0).getAsInt(), h=size.get(1).getAsInt();
			if (w<=0 || h<=0) throw new IllegalArgumentException("Invalid surface size");
			UV original=UV.FULL;
			if (kind.equals("SFRAME")) {
				if (atlasWidth<=0 || atlasHeight<=0) continue;
				var box=surface.getAsJsonArray("atlasXYWH");
				float x=box.get(0).getAsFloat(), y=box.get(1).getAsFloat();
				float right=x+box.get(2).getAsFloat(), bottom=y+box.get(3).getAsFloat();
				boolean mirror=surface.get("face").getAsString().equals("west");
				original=new UV((mirror?right:x)/atlasWidth,y/atlasHeight,(mirror?x:right)/atlasWidth,bottom/atlasHeight);
			}
			groups.computeIfAbsent(group,k->new ArrayList<>()).add(
					new Face(surface.get("id").getAsString(),kind,w,h,xyz,original));
		}
		for (var vehicle : root.getAsJsonObject("vehicles").entrySet()) {
			JsonObject positions=vehicle.getValue().getAsJsonObject().getAsJsonObject("groupPositions");
			List<Key> keys=new ArrayList<>();
			groups.forEach((group,faces)->{
				if (!positions.has(group)) return;
				for (JsonElement position : positions.getAsJsonArray(group)) {
					Key key=new Key(texture,group,position.getAsString());
					keys.add(key);
					layout.parts.put(key,faces);
				}
			});
			layout.vehicles.put(vehicle.getKey(),keys);
		}
		return layout;
	}

	public List<Slot> slots(List<String> cars) { return slots(cars,"SFRAME"); }
	public List<Slot> slots(List<String> cars,String kind) {
		List<Slot> slots=new ArrayList<>();
		for (int i=0;i<cars.size();i++) {
			String vehicle=cars.get(i);
			for (Key key:vehicles.getOrDefault(vehicle,List.of())) for (Face face:parts.get(key)) {
				if (face.kind.equals(kind)) slots.add(new Slot(face.key(vehicle,i),face.label(i),face.width,face.height,key.texture,face.original,i,vehicle,face.id));
			}
		}
		return slots;
	}
}
