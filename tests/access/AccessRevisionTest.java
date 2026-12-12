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
        String first = ticket.issue(hash,10);
        check(ticket.issue(hash,20).equals(first));
        check(p.screen(new JSONObject(),first).getJSONArray("nodes").length()==1);
        reject(() -> ticket.consume(first,changed,22));
        ticket.consume(first,hash,24);
        reject(() -> ticket.consume(first,hash,25));
        String second = ticket.issue(hash,30);
        check(!second.equals(first));
        reject(() -> ticket.consume(second,hash,60031));
        System.out.println("AccessRevisionTest OK");
    }
}
