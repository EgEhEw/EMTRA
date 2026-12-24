package com.egehew.emtra.passenger;

import org.w3c.dom.Node;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Small animated signs. Composite GIF deltas on a bounded canvas, respecting disposal and delay. */
public final class MediaClip {
	private final List<BufferedImage> frames=new ArrayList<>();
	private final List<Integer> ends=new ArrayList<>();
	private int duration;
	// Scale longer animations down so the final frames stay inside the pixel budget.
	private static final int MAX_PIXELS=120*384*216;
	public int size() { return frames.size(); }
	public int duration() { return duration; }
	public int lastFrameStart() { return size()<2 ? 0 : ends.get(size()-2); }
	public int remaining(int index,long millis) { return ends.get(index)-Math.floorMod(millis,duration); }


	public int index(long millis) {
		int time=Math.floorMod(millis,duration);
		int i=java.util.Collections.binarySearch(ends,time+1);
		return i<0 ? -i-1 : i;
	}
	public BufferedImage frame(int index) { return frames.get(index); }

	public static MediaClip read(InputStream input, PassengerSettings style) throws IOException {
		return read(input,new PassengerDisplay.Effects(style.ips,style.brightness));
	}

	static MediaClip read(InputStream input,PassengerDisplay.Effects style) throws IOException {
		return read(input,style,false);
	}

	static MediaClip read(InputStream input,PassengerDisplay.Effects style,boolean thumbnail) throws IOException {
		try (var stream=new MemoryCacheImageInputStream(input)) {
			var readers=ImageIO.getImageReaders(stream);
			if (!readers.hasNext()) throw new IOException("Unsupported media");
			ImageReader reader=readers.next();
			try {
				reader.setInput(stream);
				var clip=new MediaClip();
				if (!"gif".equalsIgnoreCase(reader.getFormatName())) throw new IOException("Expected GIF");
				Node screen=child(reader.getStreamMetadata().getAsTree("javax_imageio_gif_stream_1.0"),"LogicalScreenDescriptor");
				int w=number(screen,"logicalScreenWidth"), h=number(screen,"logicalScreenHeight");
				checkSize(w,h);
				int count=reader.getNumImages(true);
				if (count<=0) throw new IOException("Empty GIF");
				int width=PassengerDisplay.animationWidth(w);
				if (thumbnail) width=Math.min(width,192);
				int budget=thumbnail ? MAX_PIXELS/6 : MAX_PIXELS;
				while (width>0 && (long)count*width*(width*9/16)>budget) width-=16;
				if (width==0) throw new IOException("GIF exceeds decoded pixel budget");
				BufferedImage canvas=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
				for (int i=0;i<count;i++) {
					if (Thread.currentThread().isInterrupted()) throw new IOException("Media loading cancelled");
					checkSize(reader.getWidth(i),reader.getHeight(i));
					Node meta=reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
					Node descriptor=child(meta,"ImageDescriptor");
					int x=number(descriptor,"imageLeftPosition"), y=number(descriptor,"imageTopPosition");
					Node ctrl=child(meta,"GraphicControlExtension");
					int delay=ctrl==null ? 1000 : Math.max(40,number(ctrl,"delayTime")*10);
					String disposal=ctrl==null ? "none" : ctrl.getAttributes().getNamedItem("disposalMethod").getNodeValue();
					var frame=reader.read(i);
					var previous=disposal.equals("restoreToPrevious") ? canvas.copyData(null) : null;
					Graphics2D g=canvas.createGraphics();
					g.drawImage(frame,x,y,null);
					clip.frames.add(PassengerDisplay.media(canvas,style,width));
					clip.duration=Math.addExact(clip.duration,delay);
					clip.ends.add(clip.duration);
					if (previous!=null) canvas.setData(previous);
					else if (disposal.equals("restoreToBackgroundColor")) {
						g.setComposite(AlphaComposite.Clear);
						g.fillRect(x,y,frame.getWidth(),frame.getHeight());
					}
					g.dispose();
				}
				return clip;
			} finally { reader.dispose(); }
		}
	}
	private static void checkSize(int w,int h) throws IOException {
		if (w<=0 || h<=0 || (long)w*h>4194304) throw new IOException("Media exceeds 4 megapixels");
	}
	private static Node child(Node parent,String key) {
		for (Node n=parent.getFirstChild();n!=null;n=n.getNextSibling()) if (key.equals(n.getNodeName())) return n;
		return null;
	}
	private static int number(Node node,String key) {
		return Integer.parseInt(node.getAttributes().getNamedItem(key).getNodeValue());
	}
}
