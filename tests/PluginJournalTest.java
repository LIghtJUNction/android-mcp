package io.github.lightjunction.androidmcp.core;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;
import static io.github.lightjunction.androidmcp.core.PluginJournal.*;

public class PluginJournalTest {
    private static void check(boolean ok) { if(!ok)throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        String secret="DO_NOT_RECORD_98765";
        var result=new JSONObject().put("pageState","no_controls").put("peer",secret)
                .put("text",secret).put("revision",secret).put("reason",secret).put("url",secret);
        check(outcome("screen",result)==Event.NO_CONTROLS && outcome("status",result)==null);
        check(outcome("start",result.put("pageState","waiting_for_window"))==Event.WAITING);
        check(outcome("screen",result.put("pageState","ready"))==Event.READY);
        check(outcome("screen",result.put("pageState",secret))==null);
        check(!Event.INSTALLED.runtime() && !Event.CONFIGURED.runtime() && Event.LOAD_FAILED.runtime());
        check(Row.decode("0 bad.name ENABLED")==null && Row.decode("1 demo "+secret)==null);
        check(Row.decode("-1 demo CONFIGURED")==null && Row.decode("1 demo LOADED extra")==null);
        Row first=new Row(1000,"demo",Event.NO_CONTROLS);
        check(first.equals(Row.decode(first.encode())));
        check(new Row(15999,"demo",Event.NO_CONTROLS).repeated(first));
        check(!new Row(16000,"demo",Event.NO_CONTROLS).repeated(first));
        check(!new Row(1001,"other",Event.NO_CONTROLS).repeated(first));
        check(!new Row(999,"demo",Event.NO_CONTROLS).repeated(first));
        check(recentIssue(List.of(new Row(2200,"demo",Event.STOPPED),first),"demo",2500)==Event.NO_CONTROLS);
        check(recentIssue(List.of(new Row(2200,"demo",Event.READY),first),"demo",2500)==null);
        check(recentIssue(List.of(new Row(2200,"demo",Event.LOADED),
                new Row(1000,"demo",Event.LOAD_FAILED)),"demo",2500)==null);
        check(recentIssue(List.of(first),"demo",1_801_001L)==null);
        check(recentIssue(List.of(first),"other",2500)==null);
        String[] ring=new String[LIMIT];
        for(int n=0;n<LIMIT+37;n++)ring[n%LIMIT]=new Row(n,n%2==0?"demo":"other",
                n%3==0?Event.NO_CONTROLS:Event.READY).encode();
        var entries=rows(37,i->ring[i]);
        check(entries.size()==LIMIT && entries.get(0).time()==236 && entries.get(LIMIT-1).time()==37);
        check(filter(entries,"",false).size()==LIMIT && filter(entries,"missing",true).isEmpty());
        var filtered=filter(entries,"demo",true);
        check(filtered.size()==33);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        export(bytes,filtered);
        try(ZipInputStream input=new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()))){
            check(input.getNextEntry().getName().equals("events.tsv"));
            String lines=new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            check(lines.lines().count()==filtered.size()+1);
            check(!lines.contains(secret) && !lines.contains("other") && !lines.contains("READY"));
            check(lines.lines().skip(1).allMatch(s->s.endsWith("\tdemo\twarn\tNO_CONTROLS")));
            check(input.getNextEntry().getName().equals("version.txt"));
            check(new String(input.readAllBytes()).equals("Android MCP "+Rpc.VERSION+"\n"));
            check(input.getNextEntry()==null);
        }
        System.out.println("Device journal limit, event types, filtering and private ZIP export passed");
    }
}
