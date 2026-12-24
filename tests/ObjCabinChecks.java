package com.egehew.emtra.passenger;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.libraries.com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipFile;

/** Optional integration check for OBJ packs with separate EMTRA surface files and MTR vehicle definitions. */
public class ObjCabinChecks {
    private static JsonObject json(ZipFile zip,String path) throws Exception {
        try (var in=new InputStreamReader(zip.getInputStream(zip.getEntry(path)),StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(in).getAsJsonObject();
        }
    }

    public static void main(String[] args) throws Exception {
        try (var zip=new ZipFile(args[0])) {
            Map<String,JsonObject> manifests=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (var entry:zip.stream().filter(e->e.getName().endsWith("_surfaces.json")).toList()) {
                var root=json(zip,entry.getName());
                for (var id:root.getAsJsonObject("vehicles").keySet()) manifests.put(id,root);
            }
            if (manifests.isEmpty()) throw new AssertionError("Missing vehicle manifests");
            CabinPreview.findBodies(json(zip,"assets/mtr/mtr_custom_resources.json"),manifests);
            int count=0;
            for (var root:manifests.values()) {
                String model=root.get("model").getAsString();
                if (!model.endsWith(".obj")) throw new AssertionError("Not an OBJ body: "+model);
                String atlas=root.get("texture").getAsString();
                var batches=CabinPreview.batches(root);
                for (var batch:new java.util.LinkedHashSet<>(batches.values())) {
                    if (batch.getAsJsonArray("surfaces").size()>16) throw new AssertionError("Oversized cabin batch");
                    Map<String,java.awt.image.BufferedImage> images;
                    try (var mesh=zip.getInputStream(zip.getEntry("assets/"+model.replace(':','/')));
                         var png=zip.getInputStream(zip.getEntry("assets/"+atlas.replace(':','/')))) {
                        images=CabinPreview.render(batch,mesh,ImageIO.read(png));
                    }
                    for (var element:batch.getAsJsonArray("surfaces")) {
                        var face=element.getAsJsonObject();
                        if ("LINEDEST".equals(face.get("kind").getAsString())) throw new AssertionError("Unexpected route sign");
                        String id=face.get("id").getAsString();
                        var image=images.get(id);
                        if (image==null) throw new AssertionError("Missing cabin: "+id);
                        if (args.length>1) {
                            var output=Files.createDirectories(Path.of(args[1]));
                            ImageIO.write(image,"png",output.resolve("obj-"+id.replaceAll("[^a-zA-Z0-9_-]","_")+".png").toFile());
                        }
                        count++;
                    }
                }
            }
            if (count==0) throw new AssertionError("No cabin views");
            System.out.println("OBJ cabin checks passed for "+manifests.size()+" vehicles and "+count+" panels");
        }
    }
}
