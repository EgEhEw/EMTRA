import com.egehew.emtra.passenger.PassengerSettings;
import com.egehew.emtra.passenger.PassengerSettings.Sizing;
import com.egehew.emtra.passenger.SurfaceLayout.UV;
import com.egehew.emtra.passenger.SurfaceLayout;
import com.egehew.emtra.passenger.RoutePaper;
import com.egehew.emtra.passenger.CabinPreview;
import com.egehew.emtra.passenger.MultimediaScript;
import javax.imageio.ImageIO;
import java.nio.file.Path;
import java.nio.file.Files;
import org.mtr.libraries.com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipFile;

/** Optional integration check against the user's own unmodified ABB pack. */
public class AbbSurfaceChecks {
    static void close(double a,double b) {
        if (Math.abs(a-b)>0.00001) throw new AssertionError(a+" != "+b);
    }

    static void checkFit(SurfaceLayout.Face face,int w,int h) {
        var atlas=face.original();
        var pieces=SurfaceLayout.posterLayout(w,h,face.width(),face.height(),atlas,Sizing.FIT);
        var image=pieces.get(0);
        if (image.background() || !image.source().equals(UV.FULL)) throw new AssertionError("Fit cropped the PNG");
        var box=image.bounds();
        close(box.u1()+box.u2(),1);
        close(box.v1()+box.v2(),1);
        close((box.u2()-box.u1())*face.width()/((box.v2()-box.v1())*face.height()),(double)w/h);
        if (w*face.height()==h*face.width()) {
            if (pieces.size()!=1 || !box.equals(UV.FULL)) throw new AssertionError("Equal aspect ratio");
            return;
        }
        if (pieces.size()!=3) throw new AssertionError("Missing bands");
        var a=pieces.get(1);
        var b=pieces.get(2);
        for (var band:List.of(a,b)) {
            if (!band.background()) throw new AssertionError("Missing atlas texture");
            var uv=band.source();
            var rect=band.bounds();
            close((uv.u1()-atlas.u1())/(atlas.u2()-atlas.u1()),rect.u1());
            close((uv.u2()-atlas.u1())/(atlas.u2()-atlas.u1()),rect.u2());
            close((uv.v1()-atlas.v1())/(atlas.v2()-atlas.v1()),rect.v1());
            close((uv.v2()-atlas.v1())/(atlas.v2()-atlas.v1()),rect.v2());
        }
        var middle=face.vertices(box);
        var first=face.vertices(a.bounds());
        var last=face.vertices(b.bounds());
        for (int d=0;d<3;d++) {
            if (box.u1()>0) {
                close(first[3+d],middle[d]);
                close(first[6+d],middle[9+d]);
                close(last[d],middle[3+d]);
                close(last[9+d],middle[6+d]);
            } else {
                close(first[d],middle[9+d]);
                close(first[3+d],middle[6+d]);
                close(last[9+d],middle[d]);
                close(last[6+d],middle[3+d]);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        try (ZipFile zip=new ZipFile(args[0])) {
            var file=zip.getEntry("assets/mtr/emtra/abb_sgp_surfaces.json");
            var root=JsonParser.parseReader(new InputStreamReader(zip.getInputStream(file),StandardCharsets.UTF_8)).getAsJsonObject();
            var layout=SurfaceLayout.parse(root,4096,4096);
            if (args.length>1) {
                var output=Files.createDirectories(Path.of(args[1]));
                try (var model=zip.getInputStream(zip.getEntry("assets/mtr/abb.bbmodel"));
                     var png=zip.getInputStream(zip.getEntry("assets/mtr/abb_sgp.png"));
                     var js=Files.newInputStream(Path.of("examples/passenger-pack/assets/emtra/multimedia/scripts/next_station.js"))) {
                    var views=CabinPreview.render(root,model,ImageIO.read(png));
                    if (views.size()!=12 || views.keySet().stream().filter(k->k.startsWith("sframe_")).count()!=8)
                        throw new AssertionError("Expected four LCDs and eight poster frames");
                    var script=new MultimediaScript("emtra:multimedia/scripts/next_station.js",js);
                    var trip=new MultimediaScript.Trip("T4","Mescid-i Selam","Fetihkapı","Fetihkapı","Vatan","#ed9600",false,false);
                    var media=script.render(trip,1000,false).image();
                    for (var view:views.entrySet()) {
                        var image=view.getValue();
                        if (view.getKey().startsWith("sframe_")) {
                            ImageIO.write(image,"png",output.resolve("cabin-"+view.getKey()+".png").toFile());
                            continue;
                        }
                        var g=image.createGraphics();
                        int w=(int)(image.getWidth()*CabinPreview.SCREEN_SCALE),h=w*9/16;
                        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                        g.drawImage(media,(image.getWidth()-w)/2,(image.getHeight()-h)/2,w,h,null);
                        g.dispose();
                        ImageIO.write(image,"png",output.resolve("cabin-"+view.getKey()+".png").toFile());
                    }
                }
            }
            try (var input=zip.getInputStream(zip.getEntry("assets/mtr/abb_sgp.png"))) {
                var paper=RoutePaper.read(root,input);
                if (paper.size()!=4) throw new AssertionError("Expected all four ABB paper faces");
                for (var faces:layout.parts.values()) for (var face:faces) {
                    if (!face.kind().equals("LINEDEST")) continue;
                    if (!paper.containsKey(face.id())) throw new AssertionError(face.id());
                    var plane=face.paperPlane();
                    close(Math.abs(plane.tilt()),Math.toRadians(40));
                    close(plane.xyz()[0],plane.xyz()[9]);
                    double c=Math.cos(plane.tilt()),s=Math.sin(plane.tilt());
                    for (int i=0;i<12;i+=3) {
                        close(c*plane.xyz()[i]-s*plane.xyz()[i+1],face.xyz()[i]);
                        close(s*plane.xyz()[i]+c*plane.xyz()[i+1],face.xyz()[i+1]);
                        close(plane.xyz()[i+2],face.xyz()[i+2]);
                    }
                }
                System.out.println("ABB route paper: "+paper);
            }
            for (String vehicle:layout.vehicles.keySet()) {
                var slots=layout.slots(List.of(vehicle));
                int expected=vehicle.contains("TRAILER") ? 8 : 4;
                if (slots.size()!=expected) throw new AssertionError(vehicle);
                System.out.println(vehicle+" poster slots: "+slots.size());
            }
            var train=List.of("ABB_SGP","ABB_SGP_TRAILER_1","ABB_SGP_TRAILER_1","ABB_SGP_2");
            var displays=layout.slots(train,"PINFO");
            if (displays.size()!=16 || displays.stream().map(SurfaceLayout.Slot::key).distinct().count()!=16)
                throw new AssertionError("Expected 16 independent multimedia screens");
            System.out.println("ABB multimedia screens: "+displays.size());
            var slots=layout.slots(train);
            if (slots.size()!=24 || slots.stream().map(SurfaceLayout.Slot::key).distinct().count()!=24)
                throw new AssertionError("Duplicate frame assignments across cars");
            var settings=new PassengerSettings();
            settings.posters.put(slots.get(4).key(),"emtra:posters/a.png");
            settings.posters.put(slots.get(12).key(),"emtra:posters/b.png");
            var restored=PassengerSettings.decode(settings.encode());
            if (!"emtra:posters/a.png".equals(restored.posters.get(slots.get(4).key()))
                    || !"emtra:posters/b.png".equals(restored.posters.get(slots.get(12).key())))
                throw new AssertionError("Repeated trailer settings overwritten");
            var groups=SurfaceLayout.bySize(slots);
            System.out.println("Panel sizes: "+groups.entrySet().stream().map(e->e.getKey()+" ("+e.getValue().size()+")").toList());
            if (groups.size()!=3 || groups.get(new SurfaceLayout.Size(32,44)).size()!=16
                    || groups.get(new SurfaceLayout.Size(24,16)).size()!=4 || groups.get(new SurfaceLayout.Size(20,28)).size()!=4)
                throw new AssertionError("Unexpected panel groups");
            settings.setSizing(slots,Sizing.STRETCH);
            var landscape=groups.get(new SurfaceLayout.Size(24,16));
            settings.setSizing(landscape,Sizing.CROP);
            settings.setSizing(List.of(landscape.get(0)),Sizing.FIT);
            var pool=List.of("emtra:posters/a.png","emtra:posters/b.png","emtra:posters/c.png");
            var random=new java.util.Random(5);
            if (!settings.availablePosters(pool).equals(pool)) throw new AssertionError("Default pool");
            settings.posterPool=new java.util.LinkedHashSet<>(List.of(pool.get(0),pool.get(2),"emtra:posters/missing.png"));
            settings.randomizePosters(slots,pool,random);
            if (settings.posters.size()!=24 || java.util.Collections.frequency(settings.posters.values(),pool.get(0))!=12
                    || java.util.Collections.frequency(settings.posters.values(),pool.get(2))!=12)
                throw new AssertionError("Poster pool selection");
            restored=PassengerSettings.decode(settings.encode());
            if (restored.sizing(landscape.get(0).key())!=Sizing.FIT || restored.sizing(landscape.get(1).key())!=Sizing.CROP
                    || restored.sizing(slots.get(0).key())!=Sizing.STRETCH) throw new AssertionError("Resize settings");
            restored.posterPool.clear();
            restored.randomizePosters(slots,pool,random);
            if (!restored.posters.equals(settings.posters) || !PassengerSettings.decode(restored.encode()).availablePosters(pool).isEmpty())
                throw new AssertionError("Empty pool changed posters");
            var kinds=new java.util.HashSet<String>();
            for (var part:layout.parts.values()) for (var face:part) {
                kinds.add(face.kind());
                for (boolean digital:List.of(false,true)) {
                    settings.digital=digital;
                    for (var mode:PassengerSettings.Mode.values()) {
                        settings.mode=mode;
                        boolean fixed=face.poster() || face.kind().equals("LINEDEST") && (!digital || mode==PassengerSettings.Mode.IMAGE);
                        if (!face.visible(settings,true) || face.visible(settings,false)!=fixed)
                            throw new AssertionError("Unexpected distance filtering for "+face.id()+" in "+mode);
                        if (face.emissive(settings)==fixed)
                            throw new AssertionError("Unexpected lighting for "+face.id()+" in "+mode);
                    }
                }
                if (face.kind().equals("PINFO")) {
                    var overlay=face.overlay(UV.FULL,.001f);
                    if (Math.abs(overlay[0])>=Math.abs(face.xyz()[0])) throw new AssertionError("Overlay behind panel");
                }
                if (!face.poster()) continue;
                checkFit(face,1134,1387);
                checkFit(face,1600,900);
                checkFit(face,face.width(),face.height());
                var uv=face.original();
                if (Math.abs(uv.u1()-uv.u2())*4096!=face.width() || (uv.v2()-uv.v1())*4096!=face.height())
                    throw new AssertionError("Unexpected source rectangle");
            }
            if (!kinds.containsAll(List.of("LINEDEST","PINFO","SFRAME"))) throw new AssertionError(kinds);
            System.out.println("ABB surface checks passed (near/far, paper/digital): "+kinds);
        }
    }
}
