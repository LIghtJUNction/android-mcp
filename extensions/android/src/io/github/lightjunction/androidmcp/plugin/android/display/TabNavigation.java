// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import io.github.lightjunction.androidmcp.plugin.android.AppPace;
import io.github.lightjunction.androidmcp.core.control.Takeover;
import io.github.lightjunction.androidmcp.core.KernelPages;
import io.github.lightjunction.androidmcp.core.PluginEnvironment;
import android.os.SystemClock;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.json.*;

/** One verified tab transition. No package rules, arbitrary point, editor, or submit path. */
public final class TabNavigation {
    private final BackgroundTools background;
    private final JSONArray tools=new JSONArray();
    public TabNavigation(BackgroundTools pool){
        background=pool;
        if (!VisualSearch.available()) return;
        try {
            tools.put(DisplayTools.tool("background_ai_inspect",
                "应用接力。只在独立副屏比对底部标签（1 至 6 个汉字）。返回目标、当前选中位置和一次性版本。无需应用适配。",
                "package","displayId","label"));
            tools.put(DisplayTools.tool("background_ai_select",
                "应用接力。用刚才识别的原标签、包名、副屏和版本切换一个底部标签，回读选中状态。verified 为 false 时停止，不自动重试。",
                "package","displayId","label","revision"));
        } catch(JSONException invalid){throw new AssertionError(invalid);}
    }
    public void addTools(JSONArray out)throws JSONException {
        for(int i=0;i<tools.length();i++)out.put(tools.getJSONObject(i));
    }
    private record Match(TabLayout.Bar bar,int index,int score,int window,String component,String revision) {}
    private static void guard(String pkg,long epoch)throws Exception{
        Takeover.check();
        PluginEnvironment.checkScope();
        if(Takeover.epoch()!=epoch || !PluginEnvironment.scope().contains(pkg) || Thread.currentThread().isInterrupted())
            throw new IllegalStateException("授权已变化，请重新识别");
    }
    private static TabLayout.Bar layout(String component,int id,DisplayLayout size)throws Exception{
        try {
            return TabLayout.parse(SurfaceState.run("/system/bin/dumpsys","activity",component),component,id,
                    size.width(),size.height());
        }catch(java.io.IOException error){
            String reason=switch(String.valueOf(error.getMessage())){
                case "multiple_roots","ambiguous_navigation" -> "窗口或底栏不唯一";
                case "no_selectable_navigation" -> "没有可核对选中状态的底栏";
                case "unexpected_size","invalid_root","missing_root" -> "副屏布局未稳定";
                default -> "无法获取当前窗口布局";
            };
            throw new IllegalStateException(reason+"，请重新识别");
        }
    }
    private static Match inspect(AndroidDriver driver,String pkg,int id,String label,long epoch)throws Exception{
        guard(pkg,epoch);
        int window=driver.visualWindow(id);
        String component=SurfaceState.top(id,pkg);
        Platform screen=driver.navigationDisplay(id,window);
        TabLayout.Bar bar=layout(component,id,screen.layout);
        var first=bar.items().get(0);
        int height=first.h()/2;
        var band=new VisualSearch.Band(0,first.y()+first.h()-height,screen.layout.width(),height);
        var templates=VisualSearch.templates(label,screen.layout);
        int[][] scores=new int[2][];
        for(int i=0;i<2;i++){
            if(i!=0)Thread.sleep(190);
            guard(pkg,epoch);
            driver.navigationDisplay(id,window);
            var frame=VisualSearch.read(screen,id,band);
            if(frame==null)throw new IllegalStateException("副屏暂无画面");
            scores[i]=VisualSearch.compare(frame,templates,label.length());
        }
        JSONObject result=VisualSearch.located(scores[0],scores[1],band);
        if(!"candidate".equals(result.getString("match")))
            throw new IllegalStateException("未识别到唯一且稳定的底部标签 · "+result.getString("match"));
        JSONArray box=result.getJSONArray("box");
        int index=bar.locate(box.getInt(0),box.getInt(1),box.getInt(2),box.getInt(3));
        if(!bar.equals(layout(component,id,screen.layout)) || !component.equals(SurfaceState.top(id,pkg)))
            throw new IllegalStateException("页面已变化，请重新识别");
        driver.navigationDisplay(id,window);
        guard(pkg,epoch);
        String identity=screen.session+"/"+window+"/"+component+"/"+bar+"/"+label+"/"+index;
        String revision=UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
        return new Match(bar,index,result.getInt("score"),window,component,revision);
    }
    public JSONObject call(String name,JSONObject args)throws Exception{
        DisplayTools.validate(tools,name,args);
        String pkg=args.getString("package"),label=args.getString("label");
        if(!label.matches("[一-鿿]{1,6}"))throw new IllegalArgumentException("请指定一至六个汉字的底部标签");
        boolean select=name.equals("background_ai_select");
        long epoch=Takeover.epoch();
        JSONObject reply=KernelPages.call(pkg,"android",select?"click":"screen",args,checked->
            background.observe(checked.put("package",pkg),(driver,id)->{
                Match m=inspect(driver,pkg,id,label,epoch);
                JSONObject state=new JSONObject().put("package",pkg).put("displayId",id)
                    .put("role","tab").put("label",label).put("index",m.index).put("count",m.bar.items().size())
                    .put("selectedIndex",m.bar.selected()).put("selected",m.index==m.bar.selected())
                    .put("score",m.score);
                if(!select)return state.put("revision",m.revision);
                if(!m.revision.equals(checked.getString("revision")))
                    throw new IllegalStateException("页面或标签已变化，请重新识别");
                if(m.index==m.bar.selected())return state.put("clicked",false).put("verified",true);
                TabLayout.Item target=m.bar.items().get(m.index);
                AppPace.device().move(pkg,SystemClock.elapsedRealtime(),m.index,true);
                guard(pkg,epoch);
                driver.navigationTap(id,m.window,target.x()+target.w()/2,target.y()+target.h()/2);
                state.put("clicked",true).put("verified",false).put("previousIndex",m.bar.selected());
                state.remove("selected");
                state.remove("selectedIndex");
                try{
                    Thread.sleep(450);
                    Match after=inspect(driver,pkg,id,label,epoch);
                    if(m.window==after.window && m.component.equals(after.component) && m.bar.sameBar(after.bar)
                            && m.index==after.index){
                        boolean verified=after.bar.selected()==m.index;
                        state.put("selectedIndex",after.bar.selected()).put("selected",verified).put("verified",verified);
                    }
                }catch(InterruptedException stop){throw stop;}
                catch(Exception changed){state.put("reason","readback_unavailable");}
                guard(pkg,epoch);
                return state;
            }));
        if(select)reply.put("navigationState",reply.optBoolean("verified")?"VERIFIED":"NEED_READ");
        return reply;
    }
}
