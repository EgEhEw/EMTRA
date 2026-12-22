import com.egehew.emtra.passenger.*;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.serializer.JsonWriter;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.mapping.tool.PacketBufferSender;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.libraries.com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.util.List;
import java.io.File;
import javax.imageio.ImageIO;

public class PassengerChecks {
    static void check(boolean value) { if (!value) throw new AssertionError(); }

    static RouteDiagram.Stop stop(int id, String name) {
        return new RouteDiagram.Stop(id, 1000L+id, name, id==2 ? List.of(0x238bb4,0xdd4500) : List.of());
    }

    public static void main(String[] args) throws Exception {
        PassengerSettings s = new PassengerSettings();
        s.mode=PassengerSettings.Mode.MULTIPLE;
        s.routes.addAll(List.of(11L,12L));
        for (int i=0;i<1250;i++) s.media.add("emtra:multimedia/media/line_" + i + ".gif");
        s.posters.put("1/abb_sgp/sframe_L_01","emtra:posters/portrait/first.png");
        s.posters.put("1/abb_sgp/sframe_R_01","emtra:posters/portrait/second.png");
        check(PassengerSettings.decode("{}").sizing("frame")==PassengerSettings.Sizing.FIT);
        s.posterSizing.put("1/abb_sgp/sframe_L_01",PassengerSettings.Sizing.STRETCH);
        s.posterPool=new java.util.LinkedHashSet<>(s.posters.values());
        check(s.encode().length()>8192);
        var folder=Files.createTempDirectory("emtra-presets");
        var presets=new PassengerPresets(folder);
        check(presets.save("T4 Sabah",s,false));
        check(!presets.save("T4 Sabah",new PassengerSettings(),false));
        check(presets.names().equals(List.of("T4 Sabah")));
        check(new PassengerPresets(folder).load("T4 Sabah").encode().equals(s.encode()));
        check(presets.save("T4 Sabah",s,true));
        try { presets.save("../bad",s,false); throw new AssertionError(); }
        catch (java.io.IOException expected) { }
        Files.delete(folder.resolve("T4 Sabah.json"));
        Files.delete(folder);
        var full=SurfaceLayout.UV.FULL;
        var blank=new SurfaceLayout.UV(.4f,.3f,.2f,.5f);
        var stretch=SurfaceLayout.posterLayout(1134,1387,24,16,blank,PassengerSettings.Sizing.STRETCH);
        check(stretch.equals(List.of(new SurfaceLayout.Piece(full,full,false))));
        var crop=SurfaceLayout.posterLayout(1134,1387,24,16,blank,PassengerSettings.Sizing.CROP);
        check(crop.equals(List.of(new SurfaceLayout.Piece(full,SurfaceLayout.UV.cover(1134,1387,24,16),false))));
        var missing=SurfaceLayout.posterLayout(0,0,24,16,blank,PassengerSettings.Sizing.FIT);
        check(missing.equals(List.of(new SurfaceLayout.Piece(full,blank,true))));
        var uv=SurfaceLayout.UV.cover(1600,900,32,44);
        check(uv.u1()>0 && uv.u2()<1 && uv.v1()==0 && uv.v2()==1);
        var tall=SurfaceLayout.UV.cover(32,44,24,16);
        check(tall.v1()>0 && tall.v2()<1 && tall.u1()==0 && tall.u2()==1);
        PassengerData depot=new PassengerData(), train=new PassengerData(), client=new PassengerData();
        depot.save(s);
        s.routes.clear();
        train.update(depot,true,11L,"T4");
        check(train.consumeDirty() && !train.consumeDirty());
        long start=train.departure();
        train.update(depot,true,11L,"T4");
        check(!train.consumeDirty() && start>0 && train.departure()==start);
        var json=new JsonObject();
        train.write(new JsonWriter(json));
        var sender=new PacketBufferSender(Unpooled::buffer);
        sender.writeString(json.toString());
        int[] packets={0};
        sender.send(buf->{
            packets[0]++;
            PacketBufferReceiver.receive(buf,receiver->client.read(new JsonReader(
                    JsonParser.parseString(receiver.readString()))), Runnable::run);
            buf.release();
        }, Runnable::run);
        check(packets[0]>0 && client.depotRoute()==11 && client.depotNumber().equals("T4"));
        check(client.settings().posters.equals(s.posters));
        check(client.settings().posterPool.equals(s.posterPool));
        check(client.settings().posterSizing.equals(s.posterSizing));
        System.out.println("Passenger playlist round trip: "+client.settings().media.size()+" entries, "+packets[0]+" buffers");
        check(client.departure()==start && client.settings().routes.equals(List.of(11L,12L)));
        check(client.settings().media.equals(s.media));
        train.update(depot,false,11L,"T4");
        check(train.departure()==0 && train.consumeDirty() && train.depotRoute()==11);
        train.update(depot,false,12L,"T5");
        check(train.consumeDirty() && train.depotRoute()==12 && train.departure()==0);
        check(train.automaticRoute(false,13,14,15,id->true)==12);
        check(train.automaticRoute(true,13,14,15,id->true)==13);
        check(train.automaticRoute(true,13,14,15,id->id!=13)==14);
        check(train.automaticRoute(true,0,0,15,id->true)==15);
        check(train.automaticRoute(true,0,0,0,id->false)==12);
        var digital=new PassengerSettings();
        digital.digital=true;
        depot.save(digital);
        train.update(depot,false,12L,"T5");
        check(train.automaticRoute(false,13,14,15,id->true)==0);
        check(train.automaticRoute(true,13,14,15,id->true)==13);
        check(PassengerSettings.decode("{\"seconds\":0}").seconds==20);
        check(PassengerSettings.decode("{\"media\":[null]}").media.isEmpty());
        check(PassengerDisplay.frame(-1,s)==-1);
        check(PassengerDisplay.frame(2000,s)==1);
        check(PassengerDisplay.frame(4200,s)==0);
        check(PassengerDisplay.frame(5000,s)==PassengerDisplay.SEARCH_TX);
        check(PassengerDisplay.frame(6100,s)==PassengerDisplay.SEARCH_TX+3);
        check(PassengerDisplay.frame(6200,s)==PassengerDisplay.CHECK_TX);
        check(PassengerDisplay.frame(7000,s)==0);
        check(PassengerDisplay.frame(12000,s)>2);
        for (int seconds:new int[]{5,20,60}) {
            s.seconds=seconds;
            long end=seconds*1000L;
            check(PassengerDisplay.frame(end,s)==PassengerDisplay.LOGIN);
            check(PassengerDisplay.mediaTime(end+2999,s)==-1);
            check(PassengerDisplay.mediaTime(end+3000,s)==0);
        }
        s.seconds=20;
        s.boot=false;
        check(PassengerDisplay.frame(0,s)==PassengerDisplay.LOGIN);
        check(PassengerDisplay.mediaTime(2999,s)==-1 && PassengerDisplay.mediaTime(3000,s)==0);
        s.boot=true;
        check(PassengerDisplay.frame(20000,s)==100);
        var legacy=PassengerSettings.decode("""
            {"interval":10,"media":["emtra:multimedia/media/old.png","emtra:multimedia/media/movie.gif"],
             "poster":"emtra:posters/old.png","wallpaper":"emtra:multimedia/wallpapers/login.png","brightness":70}
            """);
        check(legacy.media.equals(List.of("emtra:multimedia/media/movie.gif")) && legacy.brightness==70);
        check(legacy.poster.endsWith("old.png") && legacy.wallpaper.endsWith("login.png"));
        byte[] gif=java.util.Base64.getDecoder().decode(
            "R0lGODlhCAAIAPAAAP8AAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAACAAIAAACB4SPqcvtXQAAIfkEAAoAAAAsAAAAAAgACACAAAD/AAAAAgeEj6nL7V0AADs=");
        var clip=MediaClip.read(new java.io.ByteArrayInputStream(gif),s);
        check(clip.index(0)==0 && clip.index(100)==1 && clip.index(200)==0);
        check(clip.frame(0).getRGB(10,10)!=clip.frame(1).getRGB(10,10));
        // Repeat the two-frame fixture beyond the former 408-frame cutoff.
        var longer=new java.io.ByteArrayOutputStream();
        int firstFrame=0;
        while (gif[firstFrame]!=0x21 || gif[firstFrame+1]!=(byte)0xf9) firstFrame++;
        longer.write(gif,0,firstFrame);
        for (int i=0;i<205;i++) longer.write(gif,firstFrame,gif.length-firstFrame-1);
        longer.write(0x3b);
        var extended=MediaClip.read(new java.io.ByteArrayInputStream(longer.toByteArray()),s);
        check(extended.size()==410 && extended.index(40999)==409 && extended.duration()==41000);
        check((long)extended.frame(0).getWidth()*extended.frame(0).getHeight()*extended.size()<=120L*384*216);
        var loop=new PassengerDisplay.Playlist(List.of("a.gif"));
        check(loop.position(199,clip)<0 && loop.position(200,clip)==0);
        check(loop.position(400,clip)==200 && loop.position(401,clip)==201);
        var slow=new PassengerDisplay.Playlist(List.of("a.gif","b.gif"));
        check(slow.position(1200,clip)==0); // decoding ended late
        check(slow.position(1450,clip)==100); // low FPS still presents the final frame
        check(slow.finished(1550) && !slow.transitioning(1550));
        check(slow.position(1550,clip)<0 && slow.current().equals("b.gif"));
        slow.skipBroken();
        check(slow.current().equals("a.gif") && slow.next()==null);
        slow.skipBroken();
        check(slow.current()==null);
        // The second decoder can be late or fail. Keep the old image until a
        // playable successor is ready, then perform just one black transition.
        var delayed=new PassengerDisplay.Playlist(List.of("a.gif","bad.gif","b.gif"));
        check(delayed.position(200,clip)==0 && delayed.position(300,clip)==100);
        check(!delayed.finished(399) && delayed.finished(400));
        delayed.skipNext();
        check(delayed.current().equals("a.gif") && delayed.next().equals("b.gif"));
        for (long now=400;now<2400;now+=20) {
            check(delayed.finished(now) && !delayed.transitioning(now));
        }
        check(delayed.position(2400,extended)<0 && delayed.current().equals("b.gif"));
        check(delayed.transitioning(2599) && !delayed.transitioning(2600));
        check(delayed.position(2600,extended)==0 && delayed.position(43599,extended)==40999);
        check(delayed.finished(43600));
        delayed.skipNext(); // failed wraparound to index zero
        check(delayed.current().equals("b.gif") && delayed.next()==null);
        check(delayed.position(43600,extended)==41000 && !delayed.finished(43600));
        try (var font=PassengerChecks.class.getResourceAsStream("/assets/mtr/font/noto-sans-semibold.ttf")) {
            check(font!=null);
            RouteDiagram.loadFont(font);
        }
        var t4=new RouteDiagram.Line("T4",0xffa000,List.of(stop(10,"Topkapı"),stop(11,"Fetihkapı"),
                stop(12,"Vatan"),stop(13,"Edirnekapı"),stop(14,"ŞEHİTLİK"),stop(15,"Demirkapı")),-1);
        var reversed=new java.util.ArrayList<>(t4.stops());
        java.util.Collections.reverse(reversed);
        var returning=new RouteDiagram.Line(" t4 ",t4.rgb(),reversed,1);
        var map=new PassengerSettings();
        map.roundBadge=true;
        var paper=RouteDiagram.draw(List.of(t4,returning),map);
        check(java.util.Arrays.equals(paper.getRGB(0,0,2304,256,null,0,2304),
                RouteDiagram.draw(List.of(t4),map).getRGB(0,0,2304,256,null,0,2304)));
        check((paper.getRGB(74,83)&0xffffff)==t4.rgb());
        int background=RouteDiagram.DEFAULT_PAPER.getRGB();
        try (var in=PassengerChecks.class.getResourceAsStream("/assets/emtra/textures/passenger/paper.png")) {
            check(in!=null && RouteDiagram.paperColor(in).getRGB()==background && background==0xffd9d9d9);
        }
        check(paper.getRGB(0,0)==background && paper.getRGB(205,128)==background);
        var flat=new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_ARGB);
        flat.setRGB(1,1,0xffb8bec4);
        var encodedPaper=new java.io.ByteArrayOutputStream();
        ImageIO.write(flat,"png",encodedPaper);
        var sample=RouteDiagram.paperColor(new java.io.ByteArrayInputStream(encodedPaper.toByteArray()));
        var customPaper=RouteDiagram.draw(List.of(t4),map,null,sample);
        check(customPaper.getRGB(0,0)==0xffb8bec4 && customPaper.getRGB(205,128)==0xffb8bec4);
        check((customPaper.getRGB(400,128)&0xffffff)==t4.rgb());
        map.digital=true;
        map.progress=true;
        var progress=RouteDiagram.draw(List.of(t4,returning),map);
        check(progress.getRGB(0,0)==0xfff2faff);
        check((progress.getRGB(1900,128)&0xffffff)==0xb8baba);
        check((progress.getRGB(1500,128)&0xffffff)==t4.rgb());
        if (args.length>1) {
            try (var zip=new java.util.zip.ZipFile(args[1])) {
                var item=zip.getEntry("assets/emtra/multimedia/media/spiderman_aura.gif");
                check(item!=null);
                var startDecode=System.nanoTime();
                var animation=MediaClip.read(zip.getInputStream(item),s);
                check(animation.size()==97 && animation.duration()==6470);
                check(animation.index(6469)==96 && animation.index(6470)==0);
                check(animation.index(69)==0 && animation.index(70)==1);
                for (int t=0;t<animation.duration();t++) {
                    int index=animation.index(t);
                    int left=animation.remaining(index,t);
                    check(left>0 && animation.index(t+left)==(index+1)%animation.size());
                }
                var bowser=MediaClip.read(zip.getInputStream(zip.getEntry("assets/emtra/multimedia/media/bowser.gif")),s);
                check(bowser.size()==350 && bowser.duration()==14000);
                check(bowser.index(13999)==349 && bowser.index(14000)==0);
                var playlist=new PassengerDisplay.Playlist(List.of("bowser.gif","spiderman_aura.gif"));
                check(playlist.position(200,bowser)==0);
                check(playlist.position(10200,bowser)==10000 && playlist.current().equals("bowser.gif"));
                check(playlist.position(14199,bowser)==13999);
                check(playlist.position(14200,bowser)<0 && playlist.current().equals("spiderman_aura.gif"));
                check(playlist.position(14399,animation)<0 && playlist.position(14400,animation)==0);
                check(playlist.position(20869,animation)==6469 && playlist.position(20870,animation)<0);
                check(playlist.current().equals("bowser.gif"));
                check(zip.stream().noneMatch(e->e.getName().startsWith("assets/emtra/multimedia/media/") && e.getName().endsWith(".png")));
                for (String name:List.of("metro.png","signal_206.png")) {
                    var entry=zip.getEntry("assets/emtra/posters/"+name);
                    check(entry!=null);
                    try (var png=zip.getInputStream(entry)) {
                        MediaClip.read(png,s);
                        throw new AssertionError("PNG accepted as GIF");
                    } catch (java.io.IOException expected) { }
                }
                System.out.println("GIFs decoded in "+(System.nanoTime()-startDecode)/1000000+" ms: 97 + 350 frames");
            }
        }
        var shared=stop(3,"İkitelli Sanayi");
        var a=new RouteDiagram.Line("M3",0x144c88,List.of(stop(1,"Bakırköy Sahil"),stop(2,"Özgürlük Meydanı"),
                shared,stop(4,"Başakşehir Metrokent"),stop(5,"Kayaşehir Merkez")),2);
        var b=new RouteDiagram.Line("M9",0xe99a05,List.of(stop(6,"Ataköy"),stop(7,"Yenibosna"),
                stop(8,"MASKO"),shared,stop(9,"Ziya Gökalp Mahallesi"),stop(10,"Olimpiyat")),-1);
        var c=new RouteDiagram.Line("M1B",0xd62021,List.of(a.stops().get(0),a.stops().get(1),shared,
                stop(11,"Bağcılar"),stop(12,"Kirazlı")),-1);
        var twin=new RouteDiagram.Line("M3",a.rgb(),c.stops(),-1);
        var split=RouteDiagram.draw(List.of(a,twin),s);
        check(split.getRGB(59,75)==background && split.getRGB(59,181)==background && split.getRGB(25,128)!=background);
        check(split.getRGB(2099,75)==background && split.getRGB(2099,181)==background);
        check(split.getRGB(2088,75)!=background && split.getRGB(2088,181)!=background);
        // Same station, different platform. Keep the stops aligned, with a separate ring in each lane.
        var separateStops=new java.util.ArrayList<>(b.stops());
        separateStops.set(3,new RouteDiagram.Stop(shared.stationId(),2003,shared.name(),List.of()));
        var otherPlatform=new RouteDiagram.Line("M9",b.rgb(),separateStops,-1);
        var parallel=RouteDiagram.draw(List.of(a,otherPlatform),s);
        check(parallel.getRGB(1341-11,75)==0xff000000 && parallel.getRGB(1341-11,181)==0xff000000);
        check(parallel.getRGB(1341-11,128)==background);
        var crossing=RouteDiagram.draw(List.of(a,b),s);
        check(crossing.getRGB(1341-11,128)==0xff000000);
        // The same service returns via different platforms, sharing only the terminals.
        var opposite=reversed.stream().map(stop->new RouteDiagram.Stop(stop.stationId(),
                stop.platformId()+(stop.stationId()==10 || stop.stationId()==15 ? 0 : 2000),stop.name(),List.of())).toList();
        var inbound=new RouteDiagram.Line("T4",t4.rgb(),opposite,1);
        check(RouteDiagram.opposite(t4,inbound));
        check(!RouteDiagram.opposite(t4,new RouteDiagram.Line("T5",t4.rgb(),opposite,1)));
        check(!RouteDiagram.opposite(t4,new RouteDiagram.Line("T4",t4.rgb(),t4.stops(),1)));
        var parallelReturn=RouteDiagram.draw(List.of(t4,inbound),s,inbound);
        for (var active:List.of(inbound,t4)) {
            var both=RouteDiagram.draw(List.of(t4,inbound),map,active);
            var single=RouteDiagram.draw(List.of(active),map);
            check(java.util.Arrays.equals(both.getRGB(0,0,2304,256,null,0,2304),single.getRGB(0,0,2304,256,null,0,2304)));
        }
        var missingPlatform=new RouteDiagram.Stop(2,0,"B",List.of());
        var invalid=new RouteDiagram.Line("X",0x008000,List.of(stop(1,"A"),missingPlatform,stop(3,"C")),-1);
        var unassigned=RouteDiagram.draw(List.of(invalid,invalid),s);
        check(unassigned.getRGB(1141,75)==0xff000000 && unassigned.getRGB(1141,181)==0xff000000);
        check(unassigned.getRGB(194,128)==0xff000000 && unassigned.getRGB(2088,128)==0xff000000);
        var third=RouteDiagram.draw(List.of(a,otherPlatform,new RouteDiagram.Line("M8",0x388163,b.stops(),-1)),s);
        check(third.getRGB(1334,44)==0xff000000 && third.getRGB(1334,200)==0xff000000);
        var branch=RouteDiagram.draw(List.of(a,c),s);
        check(crossing.getWidth()==9*crossing.getHeight());
        check(crossing.getRGB(1341,128)==background);
        check(branch.getRGB(1152,128)==background);
        check((branch.getRGB(430,124)&0xffffff)==a.rgb());
        check((branch.getRGB(430,132)&0xffffff)==c.rgb());
        s.roundBadge=true;
        s.digital=true;
        var circle=RouteDiagram.draw(List.of(a,b),s);
        check(circle.getRGB(21,75)!=crossing.getRGB(21,75));
        check(circle.getRGB(0,0)!=crossing.getRGB(0,0));
        // The lower edge stays clear on paper and digital maps, even with multiple lines.
        for (var diagram:List.of(paper,progress,crossing,circle)) {
            for (int y=244;y<diagram.getHeight();y++)
                check(diagram.getRGB(0,y)==diagram.getRGB(0,0));
        }
        if (args.length>0) {
            ImageIO.write(paper,"png",new File(args[0],"T4.png"));
            ImageIO.write(progress,"png",new File(args[0],"T4-digital.png"));
            ImageIO.write(split,"png",new File(args[0],"same-line-branch.png"));
            ImageIO.write(circle,"png",new File(args[0],"digital.png"));
            ImageIO.write(parallel,"png",new File(args[0],"separate-platforms.png"));
            ImageIO.write(parallelReturn,"png",new File(args[0],"T4-separate-platforms.png"));
            ImageIO.write(crossing,"png",new File(args[0],"crossing.png"));
            ImageIO.write(branch,"png",new File(args[0],"branch.png"));
            for (int n : new int[]{1,PassengerDisplay.SEARCH_TX+3,PassengerDisplay.CHECK_TX,40,100}) ImageIO.write(PassengerDisplay.draw(n,29000000,s,null),
                    "png",new File(args[0],"screen"+n+".png"));
        }
        System.out.println("Passenger information checks passed");
    }
}
