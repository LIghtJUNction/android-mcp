package io.github.lightjunction.androidmcp.core;

import android.app.AlertDialog;
import android.content.pm.PackageInfo;
import android.graphics.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import io.github.lightjunction.androidmcp.core.control.SecondaryApps;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static io.github.lightjunction.androidmcp.core.PluginJournal.*;

/** Device-only manager. The control panel remains the owner of live screen handoff. */
final class PluginPanel extends ManagerViews {
    private final PluginActivity host;
    private final LinearLayout root,top,body,bar;
    private final ScrollView scroll;
    private final List<Entry> plugins=new ArrayList<>();
    private Set<String> allowed;
    private final JSONObject labels;
    private final Map<String,android.graphics.drawable.Drawable> icons=new HashMap<>();
    private JSONObject metadata(JSONObject item){return labels.optJSONObject(item.optString("sha256"));}
    private String title(JSONObject item) {
        JSONObject info=metadata(item);
        return info==null ? item.optString("group") : info.optString(ui.language,item.optString("group"));
    }
    private int tab=1,filter=0,page=30,listPosition=0;
    private String query="",details="",logGroup="",exportGroup="";
    private boolean issues,exportIssues;
    private int grantRequest;
    private final String[] titles;
    private record Entry(JSONObject data,String group,boolean on,boolean present,boolean blocked,String subtitle) {}

    PluginPanel(PluginActivity activity,Bundle state) {
        super(activity);
        host=activity;
        JSONObject names;
        try(java.io.InputStream input=a.getAssets().open("plugin-labels.json")){
            names=new JSONObject(new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        }catch(Exception missing){names=new JSONObject();}
        labels=names;
        titles=new String[]{t("概览","概覽","Overview"),t("插件","外掛","Plugins"),t("日志","日誌","Logs")};
        if(state!=null) {
            tab=state.getInt("tab",1);filter=state.getInt("filter",0);
            query=state.getString("query",""); details=state.getString("details","");
            logGroup=state.getString("logGroup","");issues=state.getBoolean("issues");
            exportGroup=state.getString("exportGroup","");exportIssues=state.getBoolean("exportIssues");
            listPosition=state.getInt("listPosition",0);
        }
        root=box(true);
        root.setBackgroundColor(ui.paper);
        root.setOnApplyWindowInsetsListener((v,i)->{
            Insets edges=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(edges.left,edges.top,edges.right,edges.bottom);return i;
        });
        top=add(root,box(false),-1,-2,0);
        top.setPadding(dp(4),dp(6),dp(6),dp(6));
        top.setFocusableInTouchMode(true);
        scroll=add(root,new ScrollView(a),-1,0,1);
        scroll.setVerticalScrollBarEnabled(false);
        body=box(true);
        body.setPadding(dp(19),dp(6),dp(19),dp(24));
        scroll.addView(body);
        bar=add(root,box(false),-1,-2,0);
        bar.setPadding(dp(10),dp(6),dp(10),dp(8));
        a.setContentView(root);
    }

    void save(Bundle b) {
        b.putInt("tab",tab);b.putInt("filter",filter);b.putString("query",query);b.putString("details",details);
        b.putString("logGroup",logGroup);b.putBoolean("issues",issues);
        b.putString("exportGroup",exportGroup);b.putBoolean("exportIssues",exportIssues);
        b.putInt("listPosition",details.isEmpty() && tab==1 ? scroll.getScrollY() : listPosition);
    }
    void refreshApps() {
        int request=++grantRequest;
        Map<String,String> packages=new HashMap<>();
        for(Iterator<String> it=labels.keys();it.hasNext();){
            String key=it.next();
            JSONObject info=labels.optJSONObject(key);
            if(info!=null && !info.optString("app").isEmpty())packages.put(key,info.optString("app"));
        }
        new Thread(()->{
            Set<String> next=new HashSet<>();
            Map<String,android.graphics.drawable.Drawable> found=new HashMap<>();
            for(var entry:packages.entrySet())try {
                found.put(entry.getKey(),a.getPackageManager().getApplicationIcon(entry.getValue()));
            }catch(Exception ignored){}
            try {
                JSONArray ids=SecondaryApps.allowed(a.getApplicationContext());
                for(int i=0;i<ids.length();i++)next.add(ids.getString(i));
            } catch(Exception invalid) {return;}
            a.runOnUiThread(()->{
                if(!a.isDestroyed() && request==grantRequest && (!next.equals(allowed) || !found.keySet().equals(icons.keySet()))) {
                    icons.clear();icons.putAll(found);
                    allowed=next;
                    if(tab!=2 && !typing()) render();
                }
            });
        },"plugin-targets").start();
    }
    private boolean typing() { return a.getCurrentFocus() instanceof EditText; }
    void eventChanged() { if(!a.isDestroyed() && !typing()) render(); }
    private void hideInput() {
        top.requestFocus();
        a.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(),0);
    }
    private void switchTo(int next,String detail) {
        hideInput();
        boolean restore=tab==1 && !details.isEmpty() && next==1 && detail.isEmpty();
        if(tab==1 && details.isEmpty())listPosition=scroll.getScrollY();
        tab=next;details=detail;page=30;
        render();
        scroll.scrollTo(0,restore?listPosition:0);
    }
    void back() {
        if(!details.isEmpty())switchTo(1,"");
        else if(tab!=1)switchTo(1,"");
        else a.finish();
    }
    private void menu(String title,String[] items,java.util.function.IntConsumer choice) {
        new AlertDialog.Builder(a,ui.dialogTheme()).setTitle(title).setItems(items,(d,i)->choice.accept(i))
                .setNegativeButton(android.R.string.cancel,null).show();
    }
    private void loadEntries() throws Exception {
        plugins.clear();
        List<Row> recent=read(a);
        long now=System.currentTimeMillis();
        JSONArray items=PluginStore.snapshot(a).getJSONArray("plugins");
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);
            String key=item.getString("group"), target=item.optString("targetPackage");
            boolean present=false, on=item.getBoolean("enabled");
            if ("zip".equals(item.optString("format"))) present=PluginStore.present(a,item);
            else try {
                PackageInfo info=a.getPackageManager().getPackageInfo(item.getString("package"),0);
                present=info.getLongVersionCode()==item.getLong("versionCode") && info.applicationInfo.enabled;
            }catch(Exception ignored){}
            String extra="";
            boolean blocked=false;
            Event issue=recentIssue(recent,key,now);
            if(!present) {extra=t("文件或版本异常","檔案或版本異常","Check installation");blocked=true;}
            else if(!on) extra=t("已停用","已停用","Off");
            else if(!target.isEmpty() && !KernelRoot.enabled(a)) { extra=t("内核未开启","核心未開啟","Kernel control off");blocked=true; }
            else if(!target.isEmpty() && allowed!=null && !allowed.contains(target)) {
                extra=t("未授权副屏","未授權副螢幕","Target not allowed");blocked=true;
            } else if(issue!=null) {
                extra=issue==Event.NO_CONTROLS ? t("上次未读到控件","上次未讀到控制項","Last read had no controls")
                        : issue.label(ui);
                blocked=true;
            } else {
                JSONArray tools=PluginStore.availableTools(a,item);
                if(tools.length()>0){
                    Set<String> disabled=PluginConfig.disabled(item.has("settings")?item.getJSONObject("settings"):new JSONObject());
                    int count=0;
                    for(int j=0;j<tools.length();j++)if(!disabled.contains(tools.getString(j)))count++;
                    extra=count+"/"+tools.length()+t(" 项工具"," 項工具"," tools");
                } else extra=item.optString("format","apk").toUpperCase(Locale.ROOT);
            }
            plugins.add(new Entry(item,key,on,present,blocked,"v"+item.optString("versionName")+"   ·   "+extra));
        }
    }
    void render() {
        if(a.isFinishing() || a.isDestroyed())return;
        top.removeAllViews();body.removeAllViews();bar.removeAllViews();
        top.requestFocus();
        icon(top,Icon.BACK,t("返回","返回","Back"),this::back);
        TextView title=add(top,type(details.isEmpty()?titles[tab]:details,23,ui.ink,true),0,-2,1);
        title.setSingleLine();title.setEllipsize(TextUtils.TruncateAt.END);title.setAccessibilityHeading(true);
        bar.setVisibility(details.isEmpty()?View.VISIBLE:View.GONE);
        for(int i=0;i<3;i++){
            int dest=i;boolean current=i==tab;
            int color=current?ui.accent:ui.muted;
            LinearLayout button=add(bar,box(true),0,-2,1);
            button.setGravity(Gravity.CENTER); button.setSelected(current);
            button.setPadding(0,dp(3),0,dp(4));
            View mark=add(button,glyph(new Icon[]{Icon.HOME,Icon.MODULES,Icon.LOG}[i],color),60,32,0);
            if(current) mark.setBackground(shape(ui.matched,22));
            gap(button,4);
            add(button,type(titles[i],12,color,true),-2,-2,0);
            click(button,0,26,()->{if(dest==tab)scroll.smoothScrollTo(0,0);else switchTo(dest,"");});
        }
        if(host.busy) add(body,new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal),-1,6,0).setIndeterminate(true);
        try {
            if(tab==2) {
                if(plugins.isEmpty())try{loadEntries();}catch(Exception ignored){}
                logs();return;
            }
            loadEntries();
            if(tab==0)overview();
            else if(!details.isEmpty()){
                for(Entry item:plugins) if(item.group.equals(details)){ detail(item);return; }
                details="";render();
            } else catalog();
        } catch(Exception unavailable){
            empty(body,Icon.ALERT,t("无法读取插件","無法讀取外掛","Cannot load plugins"),
                    t("请重新打开管理页","請重新開啟管理頁","Reopen the manager"));
        }
    }
    private void heading(String value) {
        gap(body,19);line(body,value,13,ui.accent,true).setAccessibilityHeading(true);gap(body,6);
    }
    private int count(int index){
        int n=0;
        for(Entry e:plugins)if(matches(e,index))n++;
        return n;
    }
    private boolean matches(Entry e,int index) {
        return switch(index){case 1 -> e.on; case 2 -> !e.on; case 3 -> e.blocked; default -> true;};
    }
    private void overview() {
        boolean enabled=KernelRoot.enabled(a);
        String release;
        try { release=KernelRoot.device(); }catch(Exception unavailable){release="";}
        boolean supported=!release.isEmpty();
        LinearLayout hero=add(body,box(true),-1,-2,0);
        hero.setPadding(dp(20),dp(20),dp(20),dp(20));
        hero.setBackground(shape(ui.field,24));
        line(hero,"Android MCP    /    "+Rpc.VERSION,14,ui.muted,true);
        gap(hero,12);
        String state=host.connecting?t("连接中…","連線中…","Connecting…")
                :enabled?t("内核控制已开启","核心控制已開啟","Kernel control on")
                :supported?t("内核控制已关闭","核心控制已關閉","Kernel control off")
                :t("当前设备不支持内核控制","目前裝置不支援核心控制","Kernel control unavailable");
        add(hero,type(state,22,enabled?good:ui.ink,true),-1,-2,0);
        if(supported){
            gap(hero,8);add(hero,type(release.replace("/","   ·   "),13,ui.muted,false),-1,-2,0);
            long reply=KernelRoot.lastResponse();
            if(enabled){
                gap(hero,8);
                String observed=reply==0 ? t("等待本次连接响应","等待本次連線回應","Awaiting first response")
                        : t("上次内核响应  ","上次核心回應  ","Last response  ")
                        + new SimpleDateFormat("MM-dd HH:mm:ss",Locale.ROOT).format(new Date(reply));
                add(hero,type(observed,13,ui.muted,false),-1,-2,0);
            }
        }
        if(!host.connecting && (supported||enabled)){
            gap(hero,16);
            pill(hero,enabled?t("停用内核控制","停用核心控制","Turn off"):t("连接内核模块","連接核心模組","Connect"),true,host::changeKernel);
        }
        int failed=count(3);
        heading(t("本机","本機","Device"));
        option(body,Icon.MODULES,t("插件","外掛","Plugins"),count(1)+" / "+plugins.size()+t(" 已启用"," 已啟用"," enabled"),()->{filter=0;query="";switchTo(1,"");});
        if(failed!=0)option(body,Icon.ALERT,t("需要检查","需要檢查","Needs attention"),Integer.toString(failed),()->{filter=3;query="";switchTo(1,"");});
        option(body,Icon.DEVICE,t("副屏应用","副螢幕應用","Secondary apps"),allowed==null?"…":allowed.size()+t(" 个应用已授权"," 個應用程式已授權"," allowed apps"),host::apps);
        if(!PluginStore.localOnly(a)) {
            Switch remote=add(body,new Switch(a),-1,-2,0);
            remote.setText(t("允许 MCP 管理插件","允許 MCP 管理外掛","Allow remote plugin management"));
            remote.setTextColor(ui.ink);remote.setMinHeight(dp(54));remote.setFilterTouchesWhenObscured(true);
            remote.setChecked(PluginStore.remote(a));
            remote.setOnClickListener(v->PluginStore.remote(a,remote.isChecked()));
        }
        heading(t("最近记录","最近紀錄","Recent activity"));
        List<Row> items=read(a);
        if(items.isEmpty())line(body,t("暂无记录","暫無紀錄","No activity yet"),14,ui.muted,false);
        else for(int i=0;i<Math.min(3,items.size());i++)event(body,items.get(i));
        option(body,Icon.LOG,t("查看全部日志","檢視所有日誌","View all logs"),"",()->showLogs(""));
    }
    private void catalog() {
        if(!host.busy) icon(top,Icon.PLUS,t("安装插件","安裝外掛","Install plugin"),host::installMenu);
        icon(top,Icon.DEVICE,t("副屏应用","副螢幕應用","Secondary apps"),host::apps);
        LinearLayout search=add(body,box(false),-1,-2,0);
        search.setBackground(shape(ui.field,28));
        search.setPadding(dp(16),0,dp(3),0);
        add(search,glyph(Icon.SEARCH,ui.muted),21,21,0);
        EditText field=add(search,new EditText(a),0,-2,1);
        field.setHint(t("搜索插件或包名","搜尋外掛或套件名稱","Search plugins or packages"));
        field.setHintTextColor(ui.muted);field.setTextColor(ui.ink);field.setSingleLine();field.setTextSize(15);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        field.setBackground(null);field.setPadding(dp(10),dp(12),0,dp(12));field.setMinHeight(dp(50));
        field.setText(query);field.setSelection(query.length());field.setFilterTouchesWhenObscured(true);
        field.setOnEditorActionListener((v,i,e)->{hideInput();return true;});
        View clear=icon(search,Icon.CLEAR,t("清空搜索","清空搜尋","Clear search"),()->field.setText(""));
        clear.setVisibility(query.isEmpty()?View.INVISIBLE:View.VISIBLE);
        gap(body,14);
        LinearLayout chips=rail(body);
        gap(body,11);
        LinearLayout list=add(body,box(true),-1,-2,0);
        filters(chips,list);
        field.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int n,int after){}
            public void onTextChanged(CharSequence s,int st,int old,int count){}
            public void afterTextChanged(Editable value){
                query=value.toString();clear.setVisibility(query.isEmpty()?View.INVISIBLE:View.VISIBLE);
                rows(list);
            }
        });
    }
    private void filters(LinearLayout chips,LinearLayout list) {
        chips.removeAllViews();
        String[] names={t("全部","全部","All"),t("启用","啟用","On"),t("停用","停用","Off"),t("异常","異常","Issues")};
        for(int i=0;i<names.length;i++){
            if(i==3 && count(i)==0 && filter!=i) continue;
            int choice=i;
            if(i!=0)gap(chips,7);
            TextView chip=pill(chips,names[i]+" "+count(i),choice==filter,
                    ()->{filter=choice;hideInput();filters(chips,list);});
            chip.setPadding(dp(10),dp(8),dp(10),dp(8));
        }
        rows(list);
    }
    private void rows(LinearLayout list) {
        list.removeAllViews();
        String q=query.trim().toLowerCase(Locale.ROOT);
        for(Entry item:plugins){
            if(!matches(item,filter))continue;
            JSONObject info=metadata(item.data);
            String words=item.group+" "+item.data.optString("package")+" "+item.data.optString("targetPackage")
                    +" "+title(item.data)+" "+(info==null?"":info.optString("app")+" "+info.optString("en"));
            if(!words.toLowerCase(Locale.ROOT).contains(q))continue;
            LinearLayout row=add(list,box(false),-1,-2,0);
            row.setPadding(dp(2),dp(10),0,dp(10));row.setMinimumHeight(dp(72));
            click(row,0,16,()->switchTo(1,item.group));
            android.graphics.drawable.Drawable icon=icons.get(item.data.optString("sha256"));
            String label=title(item.data);
            if(icon!=null){
                ImageView image=add(row,new ImageView(a),42,42,0);
                image.setImageDrawable(icon);
                image.setAlpha(item.on?1f:.5f);
            }else{
                TextView monogram=add(row,type(label.substring(0,1).toUpperCase(Locale.ROOT),
                        18,item.blocked?ui.error:item.on?ui.accent:ui.muted,true),42,42,0);
                monogram.setGravity(Gravity.CENTER);
                monogram.setBackground(shape(item.on?ui.matched:ui.field,14));
                monogram.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            gap(row,13);
            LinearLayout titles=stack(row,label,item.subtitle);
            if(item.blocked)((TextView)titles.getChildAt(2)).setTextColor(ui.error);
            Switch control=add(row,new Switch(a),-2,48,0);
            control.setContentDescription(item.group+" · "+t("启用","啟用","Enable"));
            control.setMinWidth(dp(52));control.setFilterTouchesWhenObscured(true);
            control.setChecked(item.on);control.setEnabled(item.present && !host.busy);
            control.setOnClickListener(v->host.togglePlugin(item.data));
        }
        if(list.getChildCount()==0){
            if(plugins.isEmpty()) {
                empty(list,Icon.MODULES,t("暂无插件","暫無外掛","No plugins"),t("从本地 ZIP 或 Git 安装","從本機 ZIP 或 Git 安裝","Install from a ZIP or Git"));
                if(!host.busy)option(list,Icon.PLUS,t("安装插件","安裝外掛","Install plugin"),"",host::installMenu);
            } else empty(list,Icon.SEARCH,t("没有匹配的插件","沒有符合的外掛","No matches"),
                    t("更换关键词或筛选条件","更換關鍵字或篩選條件","Try another query or filter"));
        }
    }
    private void detail(Entry e) {
        JSONObject item=e.data;
        ((TextView)top.getChildAt(1)).setText(title(item));
        String url=item.optString("source"),target=item.optString("targetPackage");
        if(!host.busy)icon(top,Icon.MORE,t("更多","更多","More"),()->host.more(item));
        LinearLayout header=add(body,box(true),-1,-2,0);
        header.setPadding(dp(18),dp(18),dp(18),dp(18));header.setBackground(shape(ui.field,22));
        line(header,e.subtitle,16,e.blocked?ui.error:ui.ink,true);gap(header,8);
        TextView packageLabel=line(header,item.optString("package"),13,ui.muted,false);
        packageLabel.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        if(e.present && !host.busy){
            gap(header,12);
            pill(header,e.on?t("停用插件","停用外掛","Disable plugin"):t("启用插件","啟用外掛","Enable plugin"),true,
                    ()->host.togglePlugin(item));
        }
        if(host.busy)return;
        heading(t("管理","管理","Manage"));
        if("zip".equals(item.optString("format")))option(body,Icon.OPTIONS,t("插件配置","外掛設定","Settings"),
                t("参数与工具开关","參數與工具開關","Options and tools"),()->PluginSettings.show(a,item,host::render));
        if(!target.isEmpty())option(body,Icon.DEVICE,t("副屏作用域","副螢幕作用域","Secondary target"),target,host::apps);
        List<Row> entries=PluginJournal.filter(read(a),e.group,false);
        Row warning=null;
        Event flag=recentIssue(entries,e.group,System.currentTimeMillis());
        if(flag!=null)for(Row r:entries)if(r.event()==flag){warning=r;break;}
        Row note=warning!=null?warning:entries.isEmpty()?null:entries.get(0);
        String latest=note==null?t("暂无记录","暫無紀錄","No activity yet"):stamp(note)+"   "+note.event().label(ui);
        option(body,Icon.LOG,t("插件日志","外掛日誌","Plugin logs"),latest,()->showLogs(e.group));
        option(body,Icon.DOWN,url.isEmpty()?t("从 Git 更新","從 Git 更新","Update from Git"):t("检查更新","檢查更新","Check update"),url,()->host.update(item));
        option(body,Icon.MODULES,t("版本与来源","版本與來源","Version and origin"),
                item.optString("format","apk").toUpperCase(Locale.ROOT)+"  ·  "+item.optLong("versionCode"),()->host.info(item));
    }
    private String stamp(Row r){
        return new SimpleDateFormat("MM-dd HH:mm:ss",Locale.ROOT).format(new Date(r.time()));
    }
    private void showLogs(String group) {
        logGroup=group;issues=false;switchTo(2,"");
    }
    private String label(String group){
        if(group.isEmpty())return t("全部插件","全部外掛","All groups");
        if(SYSTEM.equals(group))return t("核心","核心","Core");
        for(Entry item:plugins)if(item.group.equals(group))return title(item.data);
        return group;
    }
    private void event(LinearLayout list,Row entry) {
        LinearLayout row=add(list,box(false),-1,-2,0);
        row.setPadding(dp(5),dp(10),dp(3),dp(10));
        View dot=add(row,new View(a),8,8,0);
        dot.setBackground(shape(entry.event().issue?ui.error:ui.dim,8));gap(row,13);
        LinearLayout texts=add(row,box(true),0,-2,1);
        line(texts,entry.event().label(ui),15,entry.event().issue?ui.error:ui.ink,true);
        gap(texts,5);
        line(texts,stamp(entry)+"   ·   "+label(entry.group()),13,ui.muted,false);
    }
    private void logs() {
        List<Row> all=read(a);
        List<Row> rows=PluginJournal.filter(all,logGroup,issues);
        if(!rows.isEmpty())icon(top,Icon.EXPORT,t("导出筛选结果","匯出篩選結果","Export filtered logs"),()->{
            exportGroup=logGroup;exportIssues=issues;host.exportLog();
        });
        icon(top,Icon.MORE,t("日志管理","日誌管理","Manage logs"),()->journalMenu());
        LinearLayout group=add(body,box(false),-1,-2,0);
        group.setPadding(dp(15),0,dp(12),0);group.setMinimumHeight(dp(50));
        add(group,type(label(logGroup),15,ui.ink,true),0,-2,1).setSingleLine();
        add(group,glyph(Icon.DOWN,ui.muted),18,18,0);
        click(group,ui.field,18,()->{
            Set<String> keys=new TreeSet<>();
            for(Row r:all)keys.add(r.group());
            try {
                JSONArray items=PluginStore.snapshot(a).getJSONArray("plugins");
                for(int i=0;i<items.length();i++)keys.add(items.getJSONObject(i).getString("group"));
            }catch(Exception ignored){}
            List<String> options=new ArrayList<>(keys);options.add(0,"");
            String[] groups=new String[options.size()];
            for(int i=0;i<groups.length;i++)groups[i]=label(options.get(i));
            menu(t("选择来源","選擇來源","Source"),groups,i->{logGroup=options.get(i);page=30;render();});
        });
        gap(body,13);
        LinearLayout chips=rail(body);
        pill(chips,t("全部","全部","All"),!issues,()->{issues=false;page=30;render();});
        gap(chips,7);
        pill(chips,t("仅异常","僅異常","Issues"),issues,()->{issues=true;page=30;render();});
        gap(chips,15);
        add(chips,type(enabled(a)?rows.size()+t(" 条记录"," 筆記錄"," events"):t("记录已暂停","記錄已暫停","Paused"),
                13,ui.muted,false),-2,-2,0);
        gap(body,9);
        if(rows.isEmpty())empty(body,Icon.LOG,t("暂无记录","暫無紀錄","No events"),
                t("仅保留最近 200 条本机事件","僅保留最近 200 筆本機事件","Up to 200 local events are kept"));
        for(int i=0;i<Math.min(rows.size(),page);i++)event(body,rows.get(i));
        if(page<rows.size())option(body,Icon.DOWN,t("加载更多","載入更多","Load more"),"",()->{page+=30;render();});
    }
    private void journalMenu() {
        boolean on=enabled(a);
        String clear=t("清空所有日志","清空所有日誌","Clear all logs");
        menu(t("日志管理","日誌管理","Manage logs"),new String[]{
                on?t("暂停记录","暫停記錄","Pause logging"):t("恢复记录","恢復記錄","Resume logging"),clear,
                t("记录范围","記錄範圍","What is logged")},i->{
            if(i==0) {enable(a,!on);render();}
            if(i==1) {
                AlertDialog confirm=new AlertDialog.Builder(a,ui.dialogTheme()).setTitle(clear)
                        .setMessage(t("删除所有插件的本机日志，包括筛选后未显示的记录。","刪除所有外掛的本機日誌，包括篩選後未顯示的記錄。",
                                "Delete all local events, including those hidden by filters?"))
                        .setNegativeButton(android.R.string.cancel,null)
                        .setPositiveButton(t("清空","清空","Clear"),(d,w)->{clear(a);page=30;render();}).show();
                confirm.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
            }
            if(i==2)new AlertDialog.Builder(a,ui.dialogTheme()).setMessage(t(
                    "仅在本机保留最近 200 条事件。记录时间、插件组和事件类型。导出包含当前筛选的全部记录和版本号。",
                    "僅在本機保留最近 200 筆事件。記錄時間、外掛群組與事件類型。匯出包含目前篩選的全部記錄與版本號。",
                    "The last 200 events stay on this device. Logs include time, plugin group and event type. Export includes all matching rows and the Core version."))
                    .setPositiveButton(android.R.string.ok,null).show();
        });
    }
    List<Row> exportRows(){return PluginJournal.filter(read(a),exportGroup,exportIssues);}
}
