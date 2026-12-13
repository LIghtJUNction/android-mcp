package io.github.lightjunction.androidmcp.core.control;

import io.github.lightjunction.androidmcp.core.control.TransferLedger.Key;
import io.github.lightjunction.androidmcp.core.control.TransferLedger.Result;

/** Host JVM, deterministic elapsed time. No Android biometrics or phone required. */
public final class TransferLedgerTest {
    static final String ID = "a".repeat(32);
    static final Key FIRST = new Key(ID,"local-A",12,"sample.app",42,0);
    static final Key NEXT = new Key("b".repeat(32),"local-A",12,"sample.app",42,0);

    static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
    static void expect(Result result, String state) {
        if (!result.state().equals(state)) throw new AssertionError(result.state()+" != "+state);
    }
    static void invalid(Runnable work) {
        try { work.run(); throw new AssertionError("accepted"); }
        catch (IllegalArgumentException expected) { }
    }

    public static void main(String[] args) {
        invalid(()->new Key("x","a",1,"sample.app",1,0));
        invalid(()->new Key(ID,"",1,"sample.app",1,0));
        invalid(()->new Key(ID,"a",1,"sample.app",0,0));
        invalid(()->new Key(ID,"a",1,"sample.app",1,10));
        invalid(()->new Key(ID,"a",1,"sample/app",1,0));
        TransferLedger t = new TransferLedger();
        expect(t.request(FIRST,"scope",false,true,0),"denied");
        expect(t.request(FIRST,"",true,false,0),"denied");
        expect(t.handle("consume",FIRST,1),"unknown");
        expect(t.request(FIRST,"scope",false,false,10),"pending");
        check(t.request(FIRST,"scope",false,false,110).expiresInMs()==119900);
        expect(t.request(NEXT,"scope",false,false,5001),"busy");
        expect(t.handle("consume",FIRST,5200),"pending");
        invalid(() -> t.handle("approve",FIRST,5400));
        check(!t.decide(NEXT,true,5800));
        check(t.decide(FIRST,true,6000));
        check(!t.decide(FIRST,true,6100));
        for (Key bad : new Key[]{NEXT,new Key(ID,"local-B",12,"sample.app",42,0),
                new Key(ID,"local-A",13,"sample.app",42,0),new Key(ID,"local-A",12,"other.app",42,0),
                new Key(ID,"local-A",12,"sample.app",43,0)}) {
            expect(t.handle("consume",bad,6300),"unknown");
            expect(t.handle("cancel",bad,6300),"unknown");
        }
        expect(t.handle("status",FIRST,6500),"approved");
        expect(t.handle("consume",FIRST,6600),"consumed");
        expect(t.handle("consume",FIRST,6601),"unknown");
        expect(t.request(FIRST,"scope",false,false,6700),"unknown");
        expect(t.request(NEXT,"scope",true,false,8000),"approved");
        expect(t.handle("consume",NEXT,53000),"expired");
        expect(t.request(FIRST,"scope",false,false,60000),"pending");
        check(!t.decide(FIRST,true,180000));
        expect(t.handle("status",FIRST,180001),"expired");
        expect(t.request(NEXT,"scope",false,false,190000),"pending");
        check(t.decide(NEXT,false,190300));
        expect(t.handle("consume",NEXT,190400),"denied");
        expect(t.request(FIRST,"scope",false,false,190500),"busy");
        expect(t.request(FIRST,"scope",false,false,196000),"pending");
        expect(t.handle("cancel",FIRST,196001),"cancelled");
        check(!t.decide(FIRST,true,197000));
        expect(t.request(NEXT,"scope",true,false,200000),"approved");
        t.refresh(200001,true,"new-scope");
        expect(t.handle("consume",NEXT,200002),"expired");
        t.request(FIRST,"scope",true,false,205000);
        t.refresh(205001,false,"scope");
        expect(t.handle("consume",FIRST,205002),"expired");
        t.request(NEXT,"scope",true,false,210000);
        t.invalidate();
        expect(t.handle("consume",NEXT,210001),"expired");
        System.out.println("TransferLedgerTest passed");
    }
}
