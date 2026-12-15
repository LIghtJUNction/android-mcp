// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Parse the actual ZIP with Core and register the API v1 entry point on the host. */
public final class ControlArchiveTest {
    public static void main(String[] argv) throws Exception {
        PluginArchive archive;
        try (var in=Files.newInputStream(Path.of(argv[0]))) { archive=PluginArchive.read(in); }
        JSONObject record=archive.record();
        String pkg=record.getString("package"), group=record.getString("group");
        if (!group.equals("android") || !pkg.equals("io.github.lightjunction.androidmcp.plugin.android"))
            throw new AssertionError("unexpected identity");
        String names=new String(archive.dex(),StandardCharsets.ISO_8859_1);
        if (!names.contains("L"+pkg.replace('.','/')+"/McpPlugin;")) throw new AssertionError("missing DEX entry");
        Object plugin=Class.forName(pkg+".McpPlugin").getConstructor(Context.class,Context.class,String.class)
                .newInstance(null,null,group);
        Router router=new Router();
        try (var registration=Plugins.register(router,group,plugin,pkg,new ActionBudget(()->1000L,null),record)) {
            JSONArray tools=router.tools();
            Set<String> surface=new HashSet<>();
            for(int i=0;i<tools.length();i++) surface.add(tools.getJSONObject(i).getString("name"));
            for (String suffix : List.of("start","stop","screen","status","swipe","tap","click","input","back",
                    "transfer_request","transfer_status","transfer_apply","transfer_cancel")) {
                if (surface.stream().noneMatch(name->name.endsWith("background_"+suffix)))
                    throw new AssertionError("missing "+suffix+" from "+surface);
            }
            if (surface.size()!=13 && surface.size()!=15) throw new AssertionError("unexpected extra tools");
            System.out.println("Core archive and registration passed ("+tools.length()+" tools)");
        }
    }
}
