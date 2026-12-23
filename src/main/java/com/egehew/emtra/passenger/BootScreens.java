package com.egehew.emtra.passenger;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.geom.Ellipse2D;

/** Fixed 640 x 360 canvas shared with PassengerDisplay. */
final class BootScreens {
	static final int GRUB=120, SYSTEMD=130, XP=141, WIN10=160;
	static final int STEP_MS=90;

	static void splash(Graphics2D g,int frame) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
		if (frame>SYSTEMD && frame<XP) {
			g.setColor(Color.BLACK);
			g.fillRect(0,0,640,360);
			g.setFont(new Font(Font.MONOSPACED,Font.PLAIN,15));
			g.setColor(Color.WHITE);
			g.fillRect(151,132,338,22);
			g.setColor(Color.BLACK);
			g.drawString("Linux",164,148);
			g.setColor(Color.WHITE);
			g.drawString("Linux (fallback initramfs)",164,171);
			g.drawString("Reboot Into Firmware Interface",164,194);
			g.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));
			g.drawString("Boot in "+(frame-SYSTEMD)+" s.",272,320);
			g.setColor(Color.GRAY);
			g.drawString("systemd-boot",272,346);
			return;
		}
		if (frame<XP) {
			g.setColor(new Color(0x2c001e));
			g.fillRect(0,0,640,360);
			g.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));
			g.setColor(Color.WHITE);
			g.drawString("GNU GRUB  version 2.06",232,31);
			g.drawRect(26,49,588,194);
			g.fillRect(30,53,581,19);
			g.setColor(new Color(0x2c001e));
			g.drawString("*Linux",34,67);
			g.setColor(Color.WHITE);
			g.drawString(" Advanced options for Linux                         >",34,85);
			g.drawString(" UEFI Firmware Settings",34,103);
			g.drawString("Use the ↑ and ↓ keys to select which entry is highlighted.",47,267);
			g.drawString("Press enter to boot the selected OS, 'e' to edit the commands",47,283);
			g.drawString("before booting or 'c' for a command-line.",47,299);
			g.drawString("The highlighted entry will be executed automatically in "+(frame-GRUB)+"s.",47,336);
			return;
		}
		g.setColor(Color.BLACK);
		g.fillRect(0,0,640,360);
		if (frame<WIN10) {
			xpLogo(g,280,66);
			g.setColor(Color.WHITE);
			g.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,13));
			g.drawString("Microsoft",222,151);
			g.setFont(new Font(Font.SANS_SERIF,Font.BOLD,36));
			g.drawString("Windows",220,184);
			g.setColor(new Color(0xff6e21));
			g.setFont(new Font(Font.SANS_SERIF,Font.BOLD,22));
			g.drawString("xp",390,164);
			g.setColor(new Color(0xc0c3cb));
			g.drawRoundRect(254,231,132,16,8,8);
			g.setPaint(new GradientPaint(0,234,new Color(0x83acff),0,244,new Color(0x2044c7)));
			for (int i=0;i<3;i++) {
				int slot=frame-XP-i;
				if (slot>=0 && slot<13) g.fillRect(256+slot*10,234,8,11);
			}
			g.setColor(Color.WHITE);
			g.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,11));
			g.drawString("Copyright © Microsoft Corporation",26,335);
			g.setFont(new Font(Font.SANS_SERIF,Font.BOLD|Font.ITALIC,18));
			g.drawString("Microsoft",518,335);
		} else {
			g.setColor(new Color(0x00a4ef));
			for (int i=0;i<2;i++) {
				int a=i==0 ? 279 : 317, b=i==0 ? 313 : 361;
				int h=i==0 ? 30 : 37, k=i==0 ? 36 : 44;
				g.fillPolygon(new int[]{a,b,b,a},new int[]{138-h,138-k,136,136},4);
				g.fillPolygon(new int[]{a,b,b,a},new int[]{140,140,138+k,138+h},4);
			}
			g.setColor(Color.WHITE);
			for (int i=0;i<6;i++) {
				double t=(frame-WIN10-i*.87)*Math.PI/10;
				double angle=t-.8*Math.sin(t);
				g.fill(new Ellipse2D.Double(318+14*Math.sin(angle),274-14*Math.cos(angle),3.7,3.7));
			}
		}
	}

	private static void xpLogo(Graphics2D g,int x,int y) {
		int[] colors={0xf34b24,0x86cc13,0x2595ed,0xffcf12};
		for (int i=0;i<4;i++) {
			int a=x+(i%2)*36-(i/2)*7, b=y+(i/2)*32, bend=i%2==0 ? -9 : 9;
			Path2D pane=new Path2D.Float();
			pane.moveTo(a,b);
			pane.quadTo(a+16,b+bend,a+33,b);
			pane.lineTo(a+27,b+29);
			pane.quadTo(a+10,b+29+bend,a-6,b+29);
			pane.closePath();
			Color color=new Color(colors[i]);
			g.setPaint(new GradientPaint(a,b,color.brighter(),a+32,b+24,color.darker()));
			g.fill(pane);
		}
	}

	static void login(Graphics2D g,boolean xp) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
		if (xp) {
			g.setColor(new Color(0x00309c));
			g.fillRect(0,0,640,360);
			g.setPaint(new GradientPaint(0,44,new Color(0x91b7f8),130,282,new Color(0x557bd7)));
			g.fillRect(0,44,640,242);
			g.setColor(Color.WHITE);
			g.drawLine(0,43,640,43);
			g.setColor(new Color(0xf19b45));
			g.drawLine(0,286,640,286);
			g.setColor(new Color(0x80ffffff,true));
			g.drawLine(320,78,320,278);
			xpLogo(g,210,105);
			g.setColor(Color.WHITE);
			g.setFont(new Font(Font.SANS_SERIF,Font.BOLD|Font.ITALIC,27));
			g.drawString("welcome",146,212);
			g.setPaint(new GradientPaint(342,0,new Color(0x133fa9),555,0,new Color(0x557bd7)));
			g.fillRoundRect(342,146,230,60,10,10);
			g.setColor(Color.WHITE);
			g.fillRoundRect(350,153,46,46,7,7);
			g.setColor(new Color(0x408ac9));
			g.fillRoundRect(352,155,42,42,6,6);
			g.setColor(Color.WHITE);
			g.fillOval(366,160,14,14);
			g.fillRoundRect(360,176,26,16,14,14);
			g.setFont(new Font(Font.SANS_SERIF,Font.BOLD,16));
			g.drawString("USER",407,181);
			g.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,12));
			g.drawString("Turn off computer",34,340);
		} else {
			g.setPaint(new GradientPaint(30,0,new Color(0x058cc6),550,340,new Color(0x012155)));
			g.fillRect(0,0,640,360);
			g.setColor(new Color(0x38ffffff,true));
			g.fillOval(272,75,96,96);
			g.setStroke(new BasicStroke(3));
			g.setColor(Color.WHITE);
			g.drawOval(304,95,32,32);
			g.drawArc(289,128,62,52,17,146);
			PassengerDisplay.center(g,"USER",208,26);
			g.setColor(new Color(0x44ffffff,true));
			g.fillRect(278,227,84,26);
			PassengerDisplay.center(g,"Sign in",245,14);
		}
	}
}
