package com.egehew.emtra.passenger;

import org.mtr.libraries.com.google.gson.JsonObject;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Color;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.TexturePaint;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Read the unprinted LINEDEST faces once per pack reload, before the model replaces them. */
public final class RoutePaper {
	private RoutePaper() {}
	private record Patch(String id,Rectangle box,boolean mirror) {}

	public static Map<String,Paint> read(JsonObject root,InputStream input) throws IOException {
		try (var stream=new MemoryCacheImageInputStream(input)) {
			var readers=ImageIO.getImageReaders(stream);
			if (!readers.hasNext()) return Map.of();
			var reader=readers.next();
			try {
				reader.setInput(stream,true,true);
				var atlas=new Rectangle(reader.getWidth(0),reader.getHeight(0));
				var faces=new ArrayList<Patch>();
				Rectangle region=null;
				for (var item:root.getAsJsonArray("surfaces")) {
					var face=item.getAsJsonObject();
					if (!"LINEDEST".equals(face.get("kind").getAsString())) continue;
					Rectangle box=rectangle(face);
					if (box==null || !atlas.contains(box)) continue;
					boolean mirror=face.has("face") && "west".equals(face.get("face").getAsString());
					faces.add(new Patch(face.get("id").getAsString(),box,mirror));
					region=region==null ? box : region.union(box);
				}
				if (region==null) return Map.of();
				// ABB's four strips occupy only ten rows of its 4096 x 4096 atlas.
				var params=reader.getDefaultReadParam();
				params.setSourceRegion(region);
				BufferedImage source=reader.read(0,params);
				Map<String,Paint> papers=new HashMap<>();
				for (var face:faces) {
					var box=face.box;
					var pixels=source.getRGB(box.x-region.x,box.y-region.y,box.width,box.height,null,0,box.width);
					Paint paint=paint(pixels,box.width,box.height,face.mirror);
					if (paint!=null) papers.put(face.id,paint);
				}
				return papers;
			} finally { reader.dispose(); }
		}
	}

	private static Rectangle rectangle(JsonObject face) {
		try {
			var box=face.getAsJsonArray("atlasXYWH");
			if (box==null || box.size()!=4) return null;
			return new Rectangle(box.get(0).getAsInt(),box.get(1).getAsInt(),
					box.get(2).getAsInt(),box.get(3).getAsInt());
		} catch (RuntimeException invalid) {
			return null; // Missing or malformed optional UVs use the legacy paper.
		}
	}

	private static Paint paint(int[] pixels,int width,int height,boolean mirror) {
		boolean flat=true,visible=false;
		for (int pixel:pixels) {
			flat &= pixel==pixels[0];
			visible |= (pixel>>>24)!=0;
		}
		if (!visible) return null;
		// Identical solid panels share a single diagram and blank texture.
		if (flat) return new Color(pixels[0],true);
		var tile=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
		for (int y=0;y<height;y++) for (int x=0;x<width;x++)
			tile.setRGB(mirror ? width-1-x : x,y,pixels[y*width+x]);
		return new TexturePaint(tile,new Rectangle(0,0,RouteDiagram.WIDTH,RouteDiagram.HEIGHT));
	}
}
