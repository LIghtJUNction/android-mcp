// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import java.io.IOException;
import java.util.*;
import java.util.regex.*;

/** Only project a single, visible, contiguous bottom bar. Never export the hierarchy. */
final class TabLayout {
    private static final Pattern NODE=Pattern.compile("^( +)([\\w.$]+)\\{(\\w+) ([A-Z.]{9}) ([A-Z.]{8}) (-?\\d+),(-?\\d+)-(-?\\d+),(-?\\d+).*");
    record Item(String key,int x,int y,int w,int h) {
        boolean contains(int l,int t,int width,int height) {
            return width>0 && height>0 && l>=x && t>=y && l+width<=x+w && t+height<=y+h;
        }
    }
    record Bar(String owner,List<Item> items,int selected) {
        int locate(int x,int y,int w,int h) throws IOException {
            for(int i=0;i<items.size();i++) if(items.get(i).contains(x,y,w,h))return i;
            throw new IOException("label_outside_tab");
        }
        boolean sameBar(Bar other) {return owner.equals(other.owner)&&items.equals(other.items);}
    }
    private record View(int depth,Item box,boolean visible,boolean selected,boolean clickable) {}

    private static Bar row(String owner,List<View> children,int width,int height) {
        if(children.size()<2||children.size()>6)return null;
        int selected=-1,x=0;
        List<Item> items=new ArrayList<>();
        Item first=children.get(0).box;
        if(first.h<height/25||first.h>height/5||first.y+first.h>height||first.y+first.h<height*9/10)return null;
        for(View v:children) {
            Item b=v.box;
            if(!v.clickable||b.y!=first.y||b.h!=first.h||Math.abs(b.w-first.w)>2||b.x!=x)return null;
            if(v.selected){if(selected!=-1)return null;selected=items.size();}
            items.add(b);
            x+=b.w;
        }
        return x==width&&selected>=0?new Bar(owner,List.copyOf(items),selected):null;
    }

    static Bar parse(String dump,String component,int display,int width,int height)throws IOException {
        boolean active=false,tree=false,extraRoot=false,ignore=false;
        String owner=null;
        ArrayDeque<View> stack=new ArrayDeque<>();
        Map<View,List<View>> groups=new IdentityHashMap<>();
        int count=0;
        for(String line:dump.split("\n")) {
            String s=line.trim();
            if(s.startsWith("ACTIVITY ")) {
                if(active)break;
                active=s.startsWith("ACTIVITY "+component+" ")&&s.contains(" displayId="+display+"(type=VIRTUAL)");
                if(active)owner=s.split(" +")[2];
                continue;
            }
            if(!active)continue;
            if(s.equals("View Hierarchy:")){
                if(extraRoot)throw new IOException("missing_root");
                extraRoot=tree;
                ignore=false;
                tree=true;
                continue;
            }
            if(!tree||ignore)continue;
            Matcher m=NODE.matcher(line);
            if(!m.matches())continue;
            if(extraRoot){
                // Android also lists a stopped Activity's detached decor in this dump.
                // Skip only explicitly invisible trees. A second visible window is ambiguous.
                if(!m.group(2).endsWith(".DecorView") || "IG".indexOf(m.group(4).charAt(0))<0)
                    throw new IOException("multiple_roots");
                extraRoot=false;
                ignore=true;
                continue;
            }
            int depth=m.group(1).length();
            while(!stack.isEmpty()&&stack.peek().depth>=depth)stack.pop();
            View parent=stack.peek();
            if(++count>5000 || depth>256 || (parent==null && (count!=1||!m.group(2).endsWith(".DecorView"))))
                throw new IOException("invalid_root");
            int x=Integer.parseInt(m.group(6)),y=Integer.parseInt(m.group(7));
            int w=Integer.parseInt(m.group(8))-x,h=Integer.parseInt(m.group(9))-y;
            if(parent!=null){x+=parent.box.x;y+=parent.box.y;}
            String flags=m.group(4);
            boolean shown=flags.charAt(0)=='V' && w>0 && h>0 && !line.contains("alpha=0.0 ")
                    && (parent==null || parent.visible);
            Item box=new Item(m.group(3),x,y,w,h);
            if(parent==null && (!shown||x!=0||y!=0||w!=width||h!=height))throw new IOException("unexpected_size");
            View v=new View(depth,box,shown,m.group(5).charAt(2)=='S',
                    flags.charAt(2)=='E'&&flags.charAt(6)=='C' && parent!=null && parent.box.contains(x,y,w,h));
            if(shown && parent!=null)groups.computeIfAbsent(parent,k->new ArrayList<>()).add(v);
            stack.push(v);
        }
        if(extraRoot)throw new IOException("missing_root");
        Bar result=null;
        for(List<View> children:groups.values()){
            Bar found=row(owner,children,width,height);
            if(found==null)continue;
            if(result!=null)throw new IOException("ambiguous_navigation");
            result=found;
        }
        if(result==null)throw new IOException("no_selectable_navigation");
        return result;
    }
}
