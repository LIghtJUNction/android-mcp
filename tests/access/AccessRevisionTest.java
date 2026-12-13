package io.github.lightjunction.androidmcp.core.access;

import org.json.JSONObject;

public final class AccessRevisionTest {
    private static void reject(Runnable r) {
        try { r.run(); throw new AssertionError("unexpected action"); }
        catch (IllegalStateException expected) {}
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    static AccessPage sample(String text) throws Exception {
        AccessPage p = new AccessPage("demo.app",3,0,0,720,1440);
        p.add(new AccessPage.Node(1,text,"","title","TextView",20,20,150,80,
                true,false,false,false,true,false,false,false));
        return p;
    }
    public static void main(String[] args) throws Exception {
        check(AccessPage.sensitive(129,"",""));
        check(AccessPage.sensitive(0,"demo.app:id/password",""));
        check(AccessPage.sensitive(0,"","输入验证码"));
        check(!AccessPage.sensitive(1,"","筛选作品"));
        AccessPage p = sample("普通页面");
        byte[] hash = p.fingerprint();
        byte[] changed = sample("另一页面").fingerprint();
        AccessPage.Ticket ticket = new AccessPage.Ticket();
        var nodes = p.screen(new JSONObject()).getJSONArray("nodes");
        var hidden = p.screen(new JSONObject().put("query","其他")).getJSONArray("nodes");
        String first = ticket.issue(hash,10,nodes);
        String filtered = ticket.issue(hash,20,hidden);
        check(!filtered.equals(first));
        check(nodes.length()==1 && hidden.length()==0);
        reject(() -> ticket.consume(filtered,hash,21,0));
        String latest = ticket.issue(hash,22,nodes);
        reject(() -> ticket.consume(first,hash,23,0));
        reject(() -> ticket.consume(latest,changed,23,0));
        ticket.consume(latest,hash,24,0);
        reject(() -> ticket.consume(latest,hash,25,0));
        String second = ticket.issue(hash,30,nodes);
        check(!second.equals(first));
        reject(() -> ticket.consume(second,hash,45030,-1));
        ticket.consume(ticket.issue(hash,45031,hidden),hash,45032,-1);
        AccessPage.History history = new AccessPage.History();
        history.record(hash,"click",2,10);
        history.record(changed,"back",-1,3010);
        history.record(hash,"click",2,6010);
        reject(() -> history.record(changed,"back",-1,9010));
        history.record(hash,"click",2,9010);
        reject(() -> history.record(hash,"click",2,12010));
        history.record(changed,"click",2,12010);
        history.record(changed,"click",2,15010);
        history.record(changed,"click",2,42010);
        System.out.println("AccessRevisionTest OK");
    }
}
