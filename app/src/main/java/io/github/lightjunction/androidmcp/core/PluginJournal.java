package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONObject;

/** Device-local event history. Records never accept free-form messages, tool arguments or exceptions. */
final class PluginJournal {
    static final int LIMIT=200;
    static final String SYSTEM="-";
    enum Event {
        INSTALLED("已安装","已安裝","Installed"),
        UPDATED("已更新","已更新","Updated"),
        ENABLED("已启用","已啟用","Enabled"),
        DISABLED("已停用","已停用","Disabled"),
        REMOVED("已移除","已移除","Removed"),
        CONFIGURED("已保存配置","已儲存設定","Settings saved"),
        ACCESS("已保存副屏范围","已儲存副螢幕範圍","Secondary access saved"),
        CONNECTED("内核连接成功","核心連線成功","Kernel connected"),
        DISCONNECTED("已停用内核控制","已停用核心控制","Kernel control off"),
        LOADED("插件已加载","外掛已載入","Plugin loaded"),
        STARTED("已启动副屏","已啟動副螢幕","Display started"),
        READY("页面可读","頁面可讀","Page readable"),
        STOPPED("已释放副屏","已釋放副螢幕","Display released"),
        WAITING("窗口切换中","視窗切換中","Waiting for window"),
        NO_CONTROLS("页面没有可用控件","頁面沒有可用控制項","No visible controls",true),
        LOAD_FAILED("插件加载失败","外掛載入失敗","Plugin load failed",true),
        CALL_FAILED("插件调用失败","外掛呼叫失敗","Plugin call failed",true),
        IMPORT_FAILED("导入失败","匯入失敗","Import failed",true),
        UPDATE_FAILED("检查更新失败","檢查更新失敗","Update check failed",true),
        CONNECT_FAILED("内核连接失败","核心連線失敗","Kernel connection failed",true),
        REQUEST_FAILED("内核请求未获确认","核心請求未獲確認","Kernel request unconfirmed",true);
        final String cn,tw,en;
        final boolean issue;
        Event(String cn,String tw,String en) { this(cn,tw,en,false); }
        Event(String cn,String tw,String en,boolean issue) {
            this.cn=cn; this.tw=tw; this.en=en; this.issue=issue;
        }
        String label(Ui ui) { return ui.t(cn,tw,en); }
        boolean runtime() {
            return switch(this) {
                case LOADED, LOAD_FAILED, CALL_FAILED, STARTED, STOPPED, READY, NO_CONTROLS, WAITING -> true;
                default -> false;
            };
        }
    }

    record Row(long time,String group,Event event) {
        Row {
            if(time<0 || group==null || (!SYSTEM.equals(group) && !group.matches(PluginStore.GROUP)) || event==null)
                throw new IllegalArgumentException();
        }
        String encode() { return time+" "+group+" "+event.name(); }
        static Row decode(String value) {
            try {
                String[] parts=value.split(" ",-1);
                return parts.length==3 ? new Row(Long.parseLong(parts[0]),parts[1],Event.valueOf(parts[2])) : null;
            } catch(RuntimeException invalid) { return null; }
        }
        boolean repeated(Row old) {
            return old!=null && event.runtime() && event==old.event && group.equals(old.group)
                    && time>=old.time && time-old.time<15_000;
        }
    }

    static Event outcome(String name,JSONObject result) {
        if (result==null || name.equals("status") || name.endsWith("_status")) return null;
        return switch(result.optString("pageState")) {
            case "no_controls" -> Event.NO_CONTROLS;
            case "waiting_for_window" -> Event.WAITING;
            case "ready" -> Event.READY;
            default -> switch(name) {
                case "start","background_start" -> result.optBoolean("running") ? Event.STARTED : null;
                case "stop","background_stop" -> Event.STOPPED;
                default -> null;
            };
        };
    }

    // Only fixed runtime codes travel from the shell host to the phone. No journal read operation.
    static void report(String group,String digest,Event event) {
        if(event==null || !event.runtime()) return;
        try {
            JSONObject message=new JSONObject().put("action","event").put("group",group)
                    .put("sha256",digest).put("event",event.name());
            io.github.lightjunction.androidmcp.core.control.ControlLink.call("plugins",message.toString());
        } catch(Exception | LinkageError ignored) {}
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("plugin-events-v1",Context.MODE_PRIVATE);
    }
    static boolean enabled(Context c) { return prefs(c).getBoolean("record",true); }
    static synchronized void enable(Context c,boolean on) { prefs(c).edit().putBoolean("record",on).apply(); }
    static synchronized void clear(Context c) {
        boolean on=enabled(c);
        prefs(c).edit().clear().putBoolean("record",on).apply();
    }

    static synchronized void add(Context c,String group,Event event) {
        try {
            if (!enabled(c)) return;
            SharedPreferences state=prefs(c);
            int next=state.getInt("next",0);
            Row row=new Row(System.currentTimeMillis(),group,event);
            if (row.repeated(Row.decode(state.getString("r"+((next+LIMIT-1)%LIMIT),"")))) return;
            state.edit().putString("r"+next,row.encode()).putInt("next",(next+1)%LIMIT).apply();
        } catch(RuntimeException ignored) { /* Diagnostics must never change the operation result. */ }
    }

    static synchronized List<Row> read(Context c) {
        var state=prefs(c);
        return rows(state.getInt("next",0),index->state.getString("r"+index,""));
    }
    static List<Row> rows(int next,java.util.function.IntFunction<String> slot) {
        List<Row> rows=new ArrayList<>();
        for(int i=1;i<=LIMIT;i++) {
            Row r=Row.decode(slot.apply(Math.floorMod(next-i,LIMIT)));
            if(r!=null) rows.add(r);
        }
        return rows;
    }
    static List<Row> filter(List<Row> all,String group,boolean issues) {
        List<Row> rows=new ArrayList<>();
        for(Row r:all) if((group.isEmpty() || r.group.equals(group)) && (!issues || r.event.issue)) rows.add(r);
        return rows;
    }

    /** Last known issue, never an assertion about a currently open display. */
    static Event recentIssue(List<Row> newestFirst,String group,long now) {
        boolean loaded=false;
        for(Row row:newestFirst) {
            if(!row.group.equals(group) || row.time>now || now-row.time>30*60_000L)continue;
            switch(row.event) {
                case DISABLED, ENABLED, INSTALLED, UPDATED, REMOVED, READY -> { return null; }
                case LOADED -> loaded=true;
                case LOAD_FAILED -> { if(!loaded)return row.event; }
                case NO_CONTROLS -> { return row.event; }
                default -> { }
            }
        }
        return null;
    }

    static void export(OutputStream out,List<Row> rows) throws IOException {
        try(ZipOutputStream zip=new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("events.tsv"));
            StringBuilder s=new StringBuilder("utc\tplugin\tlevel\tevent\n");
            for(Row r:rows) s.append(Instant.ofEpochMilli(r.time)).append('\t').append(r.group)
                    .append(r.event.issue ? "\twarn\t" : "\tinfo\t").append(r.event.name()).append('\n');
            zip.write(s.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("version.txt"));
            zip.write(("Android MCP "+Rpc.VERSION+"\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }
}
