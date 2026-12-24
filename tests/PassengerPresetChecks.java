import com.egehew.emtra.passenger.*;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;

/** Exercise the same files used by General > Save preset / Load preset, without modifying a user's presets. */
public final class PassengerPresetChecks {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        Path folder=Files.createTempDirectory("emtra-preset-check");
        try {
            if (!args[0].isEmpty()) {
                Files.copy(Path.of(args[0]),folder.resolve("Existing.json"));
                var store=new PassengerPresets(folder);
                var before=store.load("Existing");
                check(store.save("Migrated",before,false));
                var after=new PassengerPresets(folder).load("Migrated");
                check(before.encode().equals(after.encode()));
                System.out.println("Existing preset round trip: "+after.mode+" "+after.routes);
            }
            var source=new PassengerSettings();
            source.mode=PassengerSettings.Mode.MANUAL;
            source.routes.addAll(List.of(9007199254740993L,9007199254740995L));
            source.cyclePanel();
            source.cyclePanel();
            source.routeScript="emtra:route_maps/scripts/line_stops.js";
            source.script="emtra:multimedia/scripts/next_station.js";
            source.bootloader=PassengerSettings.Bootloader.GRUB;
            String screen="0/abb_sgp/pinfo_L_01";
            source.setScript(screen,"emtra:multimedia/scripts/route_banner.js");
            source.editPlaylist(screen).add("emtra:multimedia/media/spiderman_aura.gif");
            var presets=new PassengerPresets(folder);
            check(presets.save("Öğlen T4",source,false));
            var loaded=new PassengerPresets(folder).load("Öğlen T4");
            check(loaded.encode().equals(source.encode()) && loaded.scriptedMap());
            check(loaded.forScreen(screen).script.equals("emtra:multimedia/scripts/route_banner.js"));
            check(loaded.forScreen(screen).media.size()==1 && loaded.media.isEmpty());
            check(loaded.forScreen("0/abb_sgp/pinfo_R_01").script.equals(source.script));
            var displays=PassengerSettings.decode(loaded.encode());
            displays.setScript("same",displays.script(screen));
            displays.editPlaylist("same").addAll(displays.playlist(screen));
            displays.setScript("shared",displays.script);
            var targets=displays.playbackTargets();
            check(targets.get("same").equals(targets.get(screen)) && targets.get("shared").isEmpty());
            displays.editPlaylist("same").clear();
            check(!displays.playbackTargets().get("same").equals(targets.get(screen)));
            check(displays.playlist(screen).size()==1);
            var data=new PassengerData();
            data.save(loaded);
            check(data.settings().encode().equals(loaded.encode()));
            var trip=new MultimediaScript.Trip("T4","Demirkapı","Fetihkapı","Fetihkapı","Vatan","#ed9600",false,false,
                    List.of("Topkapı","Fetihkapı","Vatan","Edirnekapı","ŞEHİTLİK","Demirkapı"),1);
            var pack=Path.of("examples/passenger-pack");
            for (String id:List.of(loaded.routeScript,loaded.script,loaded.forScreen(screen).script)) {
                String file="assets/"+id.replace(':','/');
                try (InputStream in=Files.newInputStream(pack.resolve(file))) {
                    var script=new MultimediaScript(id,in);
                    check(!script.trusted() && script.error()==null);
                    var start=script.render(trip,0,false);
                    var end=script.render(trip,2000,false);
                    check(start.animate() && !end.animate() && !PassengerChecks.same(start.image(),end.image()));
                    if (!args[1].isEmpty()) try (var zip=new ZipFile(args[1])) {
                        var entry=zip.getEntry(file);
                        if (entry!=null) try (var stream=zip.getInputStream(entry)) {
                            var installed=new MultimediaScript(id,stream);
                            check(installed.hash.equals(script.hash));
                            check(PassengerChecks.same(end.image(),installed.render(trip,2000,false).image()));
                            System.out.println("Verified installed script from preset: "+id);
                        }
                    }
                }
            }
            loaded.screens.remove(screen);
            check(presets.save("Öğlen T4",loaded,true));
            check(presets.load("Öğlen T4").forScreen(screen).script.equals(source.script));
            // Multi-screen batch editing checks
            var batch=new PassengerSettings();
            var group=List.of("0/abb_sgp/pinfo_L_01","0/abb_sgp/pinfo_L_02","1/abb_sgp/pinfo_R_01");
            String gifA="emtra:multimedia/media/a.gif", gifB="emtra:multimedia/media/b.gif";
            batch.editPlaylist(group.get(0)).add(gifA);
            batch.toggleMedia(group,gifA); // partial -> add to all
            for (String k:group) check(batch.playlist(k).equals(List.of(gifA)));
            batch.toggleMedia(group,gifB); // none -> add to all
            for (String k:group) check(batch.playlist(k).equals(List.of(gifA,gifB)));
            batch.toggleMedia(group,gifA); // all -> remove from all
            for (String k:group) check(batch.playlist(k).equals(List.of(gifB)));
            batch.setScript(group,"emtra:multimedia/scripts/route_banner.js");
            var batchTargets=batch.playbackTargets();
            check(batchTargets.get(group.get(0)).equals(batchTargets.get(group.get(1)))
                    && batchTargets.get(group.get(0)).equals(batchTargets.get(group.get(2))));
            batch.clearPlaylists(group);
            for (String k:group) check(batch.playlist(k).isEmpty());
            batch.resetScreens(group);
            check(batch.screens.isEmpty());
            System.out.println("Script presets: route, shared, individual, multi-select, restore and overwrite passed");
        } finally {
            try (var files=Files.list(folder)) {
                for (var file:files.toList()) Files.delete(file);
            }
            Files.delete(folder);
        }
    }
}
