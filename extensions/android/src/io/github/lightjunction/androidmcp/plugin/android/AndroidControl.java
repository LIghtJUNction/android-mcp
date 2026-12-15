// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android;

import android.content.Context;
import io.github.lightjunction.androidmcp.core.KernelPages;
import io.github.lightjunction.androidmcp.core.PluginEnvironment;
import io.github.lightjunction.androidmcp.core.control.Takeover;
import io.github.lightjunction.androidmcp.plugin.android.display.BackgroundTools;
import io.github.lightjunction.androidmcp.plugin.android.display.TabNavigation;
import java.util.Map;
import java.util.function.ToLongFunction;
import org.json.JSONArray;
import org.json.JSONObject;

/** Android MCP plugin API v1. The host supplies the scope, handoff controller and action budget. */
public class AndroidControl implements AutoCloseable {
    private static final String PREFIX="background_";
    private final BackgroundTools background;
    private final TabNavigation tabs;
    private final AppNavigation navigation;
    private volatile boolean closed;

    public AndroidControl(Context shell, String group) {
        if (!"android".equals(group)) throw new IllegalArgumentException("需要 android 插件组");
        navigation=new AppNavigation(AppPace.device());
        background=BackgroundTools.create(shell,PluginEnvironment.independent(),
                PluginEnvironment.scope(),KernelPages::requireSession);
        tabs=new TabNavigation(background);
    }

    public int apiVersion() { return 1; }
    public boolean parallelByPackage() { return true; }
    public void bindActionBudget(ToLongFunction<Map<String,Object>> budget) {
        AppPace.device().bind(budget);
    }

    public JSONArray tools() throws Exception {
        JSONArray result=new JSONArray(), source=background.tools();
        for (int i=0;i<source.length();i++) {
            JSONObject t=new JSONObject(source.getJSONObject(i).toString());
            result.put(t.put("name",PREFIX+t.getString("name")));
        }
        tabs.addTools(result);
        return result;
    }

    public JSONObject call(String name,JSONObject args) throws Exception {
        if (closed) throw new IllegalStateException("插件已停用");
        Takeover.check();
        PluginEnvironment.checkScope();
        if (!name.startsWith(PREFIX)) throw new IllegalArgumentException("未知副屏工具");
        if (name.startsWith("background_ai_")) {
            if ("com.tencent.mm".equals(args.optString("package")) && name.equals("background_ai_select"))
                throw new IllegalStateException("该应用需要专用插件的预览和确认流程");
            return tabs.call(name,args);
        }
        String command=name.substring(PREFIX.length());
        if (command.equals("status") || command.equals("stop") || command.startsWith("transfer_"))
            return navigation.manage(command,args,background::call);
        String pkg=args.getString("package");
        if (command.equals("start")) {
            KernelPages.requireSession(pkg);
            return navigation.manage(command,args,background::call);
        }
        String op=switch (command) {
            case "tap" -> "click";
            case "swipe" -> "scroll";
            case "screen","click","input","back" -> command;
            default -> throw new IllegalArgumentException("未知副屏操作");
        };
        JSONObject fixed=new JSONObject(args.toString());
        if (!fixed.has("displayId")) {
            JSONObject state=background.call("status",new JSONObject().put("package",pkg));
            if (!state.optBoolean("active") || !pkg.equals(state.optString("package")))
                throw new IllegalStateException("请先启动目标应用副屏");
            fixed.put("displayId",state.getInt("displayId"));
        }
        return KernelPages.call(pkg,"android",op,fixed,checked->
                navigation.checkedBackground(command,checked.put("package",pkg),background::call));
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed=true;
        background.close();
    }
}
