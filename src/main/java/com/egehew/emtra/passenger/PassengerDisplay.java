package com.egehew.emtra.passenger;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Stateless boot sequence. Only a change of frame requires rasterisation. */
public final class PassengerDisplay {
	private static final int W=640, H=360;
	public static final int LOGIN=100, SEARCH_TX=110, CHECK_TX=114;
	public static final int LOGIN_MILLIS=3000;

	public static long mediaTime(long elapsed,PassengerSettings s) {
		return elapsed-(s.boot ? s.seconds*1000L : 0)-LOGIN_MILLIS;
	}

	/** One complete pass per GIF. The clock starts only when decoding has finished. */
	public static final class Playlist {
		private static final int BLACK_MILLIS=200;
		private final java.util.List<String> items;
		private int index;
		private long readyAt=BLACK_MILLIS, started=-1, switchAt=Long.MAX_VALUE;
		public Playlist(java.util.List<String> available) {
			items=new java.util.ArrayList<>(available);
		}

		public String current() { return items.isEmpty() ? null : items.get(index); }
		public String next() { return items.size()<2 ? null : items.get((index+1)%items.size()); }

		public boolean transitioning(long now) { return now<readyAt; }

		public boolean finished(long now) {
			return items.size()>1 && now>=switchAt;
		}

		public void skipNext() {
			if (items.size()<2) return;
			int next=(index+1)%items.size();
			items.remove(next);
			if (next==0) index--;
		}

		public void skipBroken() {
			items.remove(index);
			if (index>=items.size()) index=0;
			started=-1;
			switchAt=Long.MAX_VALUE;
		}

		// Negative positions indicate a black transition. A single GIF loops without one.
		public long position(long now,MediaClip clip) {
			if (transitioning(now)) return -1;
			if (finished(now)) {
				index=(index+1)%items.size();
				started=-1;
				switchAt=Long.MAX_VALUE;
				readyAt=now+BLACK_MILLIS;
				return -1;
			}
			if (started<0) started=now;
			long elapsed=Math.max(0,now-started);
			if (items.size()==1) return elapsed;
			// On slow frames, present the final image before switching instead of wrapping.
			if (elapsed>=clip.duration()) elapsed=clip.lastFrameStart();
			if (elapsed>=clip.lastFrameStart()) switchAt=started+clip.duration();
			return elapsed;
		}
	}

	private static final String[] LOG = {
		"Started Journal Service.", "Mounted Kernel Configuration File System.",
		"Started udev Kernel Device Manager.", "Finished Coldplug All udev Devices.",
		"Found device /dev/sda1.", "Finished File System Check on /dev/sda1.",
		"Mounted /boot.", "Reached target Local File Systems.",
		"Started Network Time Synchronization.", "Reached target System Initialization.",
		"Started D-Bus System Message Bus.", "Started Login Service.",
		"Started Network Manager.", "Reached target Network.",
		"Started Avahi mDNS/DNS-SD Stack.", "Started System Logging Service.",
		"Started EMTRA Passenger Information Service.", "Reached target Multi-User System.",
		"Started Simple Desktop Display Manager.", "Reached target Graphical Interface."
	};
	private static final int[] TICKS = {70,71,73,75,83,86,87,89,97,100,103,108,110,121,128,131,148,151,164,169};

	public static int frame(long elapsedMillis, PassengerSettings s) {
		if (!s.screen || !s.enabled || elapsedMillis < 0) return -1;
		long tick = elapsedMillis / (s.seconds*5L);
		if (!s.boot || tick >= 200) return LOGIN;
		if (tick < 10 || tick >= 180 || tick>=40 && tick<43 || tick>=45 && tick<50) return 0;
		if (tick < 45) return 1;
		if (tick < 62) return SEARCH_TX+(int)((tick-50)/3);
		if (tick < 69) return CHECK_TX;
		if (tick < 72) return 0;
		switch (s.bootStyle) {
			case LINUX -> {
				if (tick<104) {
					int base=s.bootloader==PassengerSettings.Bootloader.GRUB ? BootScreens.GRUB : BootScreens.SYSTEMD;
					return base+(int)((104*s.seconds*5L-elapsedMillis+999)/1000);
				}
				tick=72+(tick-104)*108/76;
			}
			case WINDOWS_XP -> { return BootScreens.XP+(int)(elapsedMillis/BootScreens.STEP_MS%15); }
			case WINDOWS_10 -> { return BootScreens.WIN10+(int)(elapsedMillis/BootScreens.STEP_MS%20); }
		}
		int lines = 0;
		while (lines < TICKS.length && tick >= TICKS[lines]) lines++;
		return 2 + lines*2 + (int)(tick/5%2);
	}

	public static BufferedImage draw(int frame, long minute, PassengerSettings s, BufferedImage wallpaper) {
		return draw(frame,minute,s.bootStyle,new Effects(s.ips,s.brightness),wallpaper,W,H);
	}

	record Effects(int ips,int brightness) {}

	public static boolean showWatermark(PassengerSettings s,long elapsed) {
		return s.watermark() && frame(elapsed,s)==LOGIN;
	}

	// One shared 2x overlay for the bottom right of the screen, independent of GIF resolution.
	public static final SurfaceLayout.UV WATERMARK=new SurfaceLayout.UV(.6f,.8f,1,1);
	public static BufferedImage watermarkImage() {
		var image=new BufferedImage(512,144,BufferedImage.TYPE_INT_ARGB);
		Graphics2D g=image.createGraphics();
		g.scale(2,2);
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
		g.setStroke(new BasicStroke(2.2f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
		watermarkLine(g,"Activate Windows",18,29);
		watermarkLine(g,"Go to Settings to activate Windows.",13,48);
		g.dispose();
		return image;
	}

	private static void watermarkLine(Graphics2D g,String text,int size,int y) {
		Font font=new Font(Font.SANS_SERIF,Font.PLAIN,size);
		var context=g.getFontRenderContext();
		double scale=Math.min(1,228/font.getStringBounds(text,context).getWidth());
		Shape glyphs=font.deriveFont((float)(scale*size)).createGlyphVector(context,text).getOutline(12,y);
		g.setColor(new Color(0x20242a));
		g.draw(glyphs);
		g.setColor(Color.WHITE);
		g.fill(glyphs);
	}

	static BufferedImage media(BufferedImage source,Effects effects,int width) {
		return draw(101,0,null,effects,source,width,width*9/16);
	}

	static int animationWidth(int width) {
		return Math.min(384,Math.max(208,(width+15)/16*16));
	}

	private static BufferedImage draw(int frame,long minute,PassengerSettings.BootStyle style,Effects s,BufferedImage wallpaper,int width,int height) {
		BufferedImage image = new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.scale((double)width/W,(double)height/H);
		g.setColor(frame < 0 ? Color.BLACK : new Color(0x05070d));
		g.fillRect(0,0,W,H);
		if (frame == 1) {
			g.setFont(new Font(Font.MONOSPACED,Font.BOLD,24));
			g.setColor(Color.WHITE);
			g.drawString("NO SIGNAL",320-g.getFontMetrics().stringWidth("NO SIGNAL")/2,188);
		} else if (frame>=SEARCH_TX && frame<=CHECK_TX) {
			// HDMI receiver OSD, independent of the OS boot console.
			String message=frame==CHECK_TX ? "Check TX's input signal" : "Searching TX"+".".repeat(frame-SEARCH_TX);
			g.setFont(new Font(Font.MONOSPACED,Font.BOLD,16));
			g.setColor(Color.BLACK);
			g.drawString(message,20,32);
			g.setColor(Color.WHITE);
			g.drawString(message,19,31);
		} else if (frame == 101) {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(wallpaper,0,0,W,H,null);
		} else if (frame == LOGIN) {
			if (style.windows()) BootScreens.login(g,style==PassengerSettings.BootStyle.WINDOWS_XP);
			else login(g,minute,wallpaper);
		} else if (frame>=BootScreens.GRUB) {
			BootScreens.splash(g,frame);
		} else if (frame>=2) {
			g.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));
			int lines=(frame-2)/2;
			int y=15;
			for (int i=Math.max(0,lines-19);i<lines;i++,y+=17) {
				g.setColor(new Color(0xd8d8d8));
				g.drawString("[    ] "+LOG[i],6,y);
				g.setColor(new Color(0x65db51));
				g.drawString("OK",6+g.getFontMetrics().stringWidth("[ "),y);
			}
			if ((frame&1)==0) g.fillRect(6,y,8,2);
		}
		if (frame>=0 && s.ips>0) {
			g.setPaint(new RadialGradientPaint(320,180,370,new float[]{0,.72f,1},
					new Color[]{new Color(0,true),new Color(0,true),new Color(110,142,214,s.ips*10)}));
			g.fillRect(0,0,W,H);
			g.setColor(new Color(0,0,0,s.ips*5));
			for (int x=1;x<W;x+=3) g.drawLine(x,0,x,H);
			for (int y=1;y<H;y+=3) g.drawLine(0,y,W,y);
		}
		g.setColor(new Color(0,0,0,255*(100-s.brightness)/100));
		g.fillRect(0,0,W,H);
		g.dispose();
		return image;
	}

	private static void login(Graphics2D g,long minute,BufferedImage wallpaper) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
		g.setPaint(new GradientPaint(30,0,new Color(0x178fa3),480,360,new Color(0x312458)));
		g.fillRect(0,0,W,H);
		if (wallpaper!=null) g.drawImage(wallpaper,0,0,W,H,null);
		else {
			g.setColor(new Color(0x3547c4d7,true));
			g.fillPolygon(new int[]{0,0,412,150},new int[]{0,360,360,175},4);
			g.setColor(new Color(0x50323689,true));
			g.fillPolygon(new int[]{35,490,640,640},new int[]{360,115,190,360},4);
		}
		g.setColor(new Color(0x4809182c,true));
		g.fillRect(0,0,W,H);
		var time = Instant.ofEpochSecond(minute*60).atZone(ZoneId.systemDefault());
		center(g,time.format(DateTimeFormatter.ofPattern("HH:mm")),66,45);
		center(g,time.format(DateTimeFormatter.ofPattern("EEEE, d MMMM",Locale.getDefault())),87,15);
		g.setColor(new Color(0xf1f4fa));
		g.fillOval(288,124,64,64);
		g.setColor(new Color(0x708496));
		g.fillOval(308,135,24,24);
		g.fillRoundRect(299,162,42,16,16,16);
		center(g,"USER",211,17);
		g.setColor(new Color(0xedffffff,true));
		g.fillRoundRect(231,224,178,27,6,6);
		g.setColor(new Color(0x4a5260));
		g.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,13));
		g.drawString("Password",241,242);
		g.drawString("→",389,242);
		g.setStroke(new BasicStroke(1.7f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
		g.setColor(Color.WHITE);
		g.drawArc(392,293,16,16,128,284);
		g.drawLine(400,290,400,299);
		g.drawArc(312,293,16,16,55,298);
		g.drawLine(325,293,325,299);
		g.drawLine(320,296,325,299);
		g.drawArc(232,293,16,16,90,268);
		g.drawArc(239,286,16,16,180,95);
		centerAt(g,"Sleep",240,326,12);
		centerAt(g,"Restart",320,326,12);
		centerAt(g,"Shut Down",400,326,12);
		g.setColor(new Color(0x90ffffff,true));
		g.drawString("Plasma (X11)",12,348);
	}

	static void center(Graphics2D g,String text,int y,int size) {
		centerAt(g,text,W/2,y,size);
	}

	private static void centerAt(Graphics2D g,String text,int x,int y,int size) {
		g.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,size));
		g.setColor(Color.WHITE);
		g.drawString(text,x-g.getFontMetrics().stringWidth(text)/2,y);
	}
}
