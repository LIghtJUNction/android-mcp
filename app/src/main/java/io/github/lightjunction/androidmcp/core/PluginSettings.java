package io.github.lightjunction.androidmcp.core;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.util.*;
import org.json.*;

/** The phone owns settings. All edits, including Reset, stay local until Save. */
final class PluginSettings {
    private final Activity activity;
    private final Ui ui;
    private final LinearLayout body;
    private final Map<String,Switch> tools = new LinkedHashMap<>();
    private final Set<String> disabled = new LinkedHashSet<>();
    private final List<Runnable> defaults = new ArrayList<>();
    private final List<ReadField> fields = new ArrayList<>();
    private interface ReadField { boolean read(JSONObject values) throws JSONException; }

    static void show(Activity activity, JSONObject item, Runnable refresh) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        PluginSettings form = new PluginSettings(activity);
        try { form.open(item,refresh); }
        catch (Exception invalid) { form.error(); }
    }

    private PluginSettings(Activity activity) {
        this.activity = activity;
        ui = Ui.of(activity);
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22),dp(6),dp(22),dp(12));
    }

    private int dp(int n) { return Math.round(n*activity.getResources().getDisplayMetrics().density); }

    private void error() {
        Toast.makeText(activity,ui.t("请检查配置和插件版本","請檢查設定和外掛版本",
                "Check the settings and plugin version."),Toast.LENGTH_LONG).show();
    }

    private TextView label(String text) {
        TextView v = new TextView(activity);
        v.setText(text);
        v.setTextColor(ui.muted);
        v.setTextSize(14);
        v.setPadding(0,dp(12),0,dp(4));
        body.addView(v,-1,-2);
        return v;
    }

    private Switch toggle(String text, boolean checked, boolean initial) {
        Switch s = new Switch(activity);
        s.setText(text);
        s.setTextSize(15);
        s.setTextColor(ui.ink);
        s.setSwitchPadding(dp(8));
        s.setMinHeight(dp(52));
        s.setFilterTouchesWhenObscured(true);
        s.setChecked(checked);
        body.addView(s,-1,-2);
        defaults.add(() -> s.setChecked(initial));
        return s;
    }

    private void field(JSONObject definition, JSONObject values) throws JSONException {
        String key = definition.getString("key"), title = definition.getString("label");
        String type = definition.getString("type");
        if (type.equals("boolean")) {
            Switch control = toggle(title,values.getBoolean(key),definition.getBoolean("default"));
            fields.add(next -> { next.put(key,control.isChecked()); return true; });
            return;
        }
        boolean integer = type.equals("integer");
        int min = definition.optInt("min",Integer.MIN_VALUE);
        int max = definition.optInt("max",Integer.MAX_VALUE);
        TextView caption = label(title);
        EditText value = new EditText(activity);
        value.setId(View.generateViewId());
        caption.setLabelFor(value.getId());
        value.setTextColor(ui.ink);
        value.setSingleLine();
        value.setFilterTouchesWhenObscured(true);
        value.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        value.setInputType(integer ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        value.setFilters(new InputFilter[]{new InputFilter.LengthFilter(integer ? 11 : 256)});
        value.setText(String.valueOf(values.get(key)));
        body.addView(value,-1,-2);
        defaults.add(() -> {
            value.setError(null);
            value.setText(String.valueOf(definition.opt("default")));
        });
        fields.add(next -> {
            String text = value.getText().toString();
            if (!integer) { next.put(key,text); return true; }
            try {
                int n = Integer.parseInt(text.trim());
                if (n < min || n > max) throw new NumberFormatException();
                next.put(key,n);
                return true;
            } catch (NumberFormatException invalid) {
                value.requestFocus();
                value.setError(ui.t("请输入 %d 到 %d 之间的整数","請輸入 %d 到 %d 之間的整數",
                        "Enter an integer from %d to %d.",min,max));
                return false;
            }
        });
    }

    private String toolTitle(String name) {
        String local = name.startsWith("background_") ? name.substring(11) : name;
        String hint = switch (local) {
            case "start" -> ui.t("启动","啟動","Start");
            case "stop" -> ui.t("停止","停止","Stop");
            case "status" -> ui.t("状态","狀態","Status");
            case "screen" -> ui.t("读取页面","讀取頁面","Read screen");
            case "click" -> ui.t("点击控件","點按控制項","Tap control");
            case "tap" -> ui.t("坐标点击","座標點按","Tap at position");
            case "input" -> ui.t("输入文字","輸入文字","Enter text");
            case "swipe" -> ui.t("滑动","滑動","Swipe");
            case "back" -> ui.t("返回","返回","Back");
            case "search" -> ui.t("搜索","搜尋","Search");
            case "open_chat" -> ui.t("打开会话","開啟對話","Open chat");
            case "open_search" -> ui.t("打开搜索","開啟搜尋","Open search");
            case "search_peer" -> ui.t("搜索联系人","搜尋聯絡人","Find contact");
            case "open_result" -> ui.t("打开联系人结果","開啟聯絡人結果","Open contact result");
            case "send_text" -> ui.t("发送文字","傳送文字","Send text");
            case "publish" -> ui.t("发布","發佈","Publish");
            case "draft" -> ui.t("存草稿","儲存草稿","Save draft");
            default -> "";
        };
        if (hint.isEmpty()) return name;
        String prefix = name.equals(local) ? "" : ui.t("副屏 · ","副螢幕 · ","Secondary · ");
        return prefix + hint + "\n" + name;
    }

    private void open(JSONObject item, Runnable refresh) throws Exception {
        String group = item.getString("group");
        long version = item.getLong("versionCode");
        JSONArray schema = PluginConfig.schema(item);
        JSONObject values = PluginConfig.values(item);
        for (int i=0; i<schema.length(); i++) field(schema.getJSONObject(i),values);
        JSONObject settings = item.optJSONObject("settings");
        JSONArray off = settings==null ? null : settings.optJSONArray("disabledTools");
        if (off!=null) for (int i=0; i<off.length(); i++) disabled.add(off.getString(i));
        JSONArray catalog = PluginStore.availableTools(activity,item);
        if (catalog==null || catalog.length()==0) {
            label(ui.t("启用插件并连接服务，刷新工具列表后重新打开配置。原有工具开关会保留。",
                    "啟用外掛並連線服務，重新整理工具清單後再開啟設定。原有工具開關會保留。",
                    "Enable the plugin, connect and refresh the tool list, then reopen settings. Existing switches are preserved."));
        } else {
            TextView count=label("");
            EditText search=new EditText(activity);
            search.setHint(ui.t("搜索工具","搜尋工具","Filter tools"));
            search.setSingleLine();
            search.setTextSize(15);
            search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            search.setFilterTouchesWhenObscured(true);
            search.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            body.addView(search,-1,-2);
            ManagerViews views=new ManagerViews(activity);
            LinearLayout row=views.rail(body);
            String[] labels={ui.t("全选","全選","All"),ui.t("反选","反選","Invert"),ui.t("清空","清空","None")};
            for(int i=0;i<3;i++){
                int mode=i;
                if(i!=0)views.gap(row,6);
                views.pill(row,labels[i],false,()->{
                    for(Switch tool:tools.values())if(tool.getVisibility()==View.VISIBLE)
                        tool.setChecked(mode==0 || mode==1 && !tool.isChecked());
                });
            }
            for (int i=0; i<catalog.length(); i++) {
                String name = catalog.getString(i);
                if (!tools.containsKey(name)) tools.put(name,toggle(toolTitle(name),!disabled.contains(name),true));
            }
            Runnable recount=()->{
                int shown=0,active=0;
                for(Switch tool:tools.values())if(tool.getVisibility()==View.VISIBLE){
                    shown++;if(tool.isChecked())active++;
                }
                count.setText(ui.t("当前工具  %d / %d 已启用","目前工具  %d / %d 已啟用","Visible tools  %d / %d on",active,shown));
            };
            for(Switch tool:tools.values())tool.setOnCheckedChangeListener((button,checked)->recount.run());
            recount.run();
            search.addTextChangedListener(new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence s,int st,int n,int after){}
                public void onTextChanged(CharSequence s,int st,int old,int n){}
                public void afterTextChanged(android.text.Editable value){
                    String term=value.toString().trim().toLowerCase(Locale.ROOT);
                    for(Switch tool:tools.values())tool.setVisibility(tool.getText().toString().toLowerCase(Locale.ROOT)
                            .contains(term)?View.VISIBLE:View.GONE);
                    recount.run();
                }
            });
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(activity,ui.dialogTheme())
                .setTitle(ui.t("配置","設定","Settings")+" · "+group)
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel,null)
                .setNeutralButton(ui.t("重置","重設","Reset"),null)
                .setPositiveButton(ui.t("保存","儲存","Save"),null)
                .show();
        Button reset = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        reset.setFilterTouchesWhenObscured(true);
        save.setFilterTouchesWhenObscured(true);
        reset.setEnabled(!defaults.isEmpty());
        save.setEnabled(!defaults.isEmpty());
        reset.setOnClickListener(v -> defaults.forEach(Runnable::run));
        save.setOnClickListener(v -> {
            try {
                JSONObject next = new JSONObject();
                for (ReadField field : fields) if (!field.read(next)) return;
                // Keep entries missing from a temporarily unavailable or partial catalog.
                Set<String> denied = new LinkedHashSet<>(disabled);
                tools.forEach((name,control) -> {
                    if (control.isChecked()) denied.remove(name);
                    else denied.add(name);
                });
                PluginStore.configure(activity,group,version,new JSONObject()
                        .put("disabledTools",new JSONArray(denied)).put("values",next));
            } catch (Exception invalid) { error(); return; }
            dialog.dismiss();
            refresh.run();
        });
    }
}
