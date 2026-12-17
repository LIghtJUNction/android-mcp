package io.github.lightjunction.androidmcp.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

public final class KernelBundleTest {
    interface Step { void run() throws Exception; }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void rejects(Step step) throws Exception {
        try { step.run(); }
        catch (IllegalArgumentException | IllegalStateException | IOException expected) { return; }
        throw new AssertionError("Unexpectedly accepted input");
    }
    private static void entry(ZipOutputStream zip, String name, byte[] bytes) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
    private static void bundle(Path file) throws Exception {
        String dir=KernelBundle.directory("5.10.236-android12-9-o-gbd5aca96f451","aarch64",4096);
        check(dir.equals("assets/amcp-kernel/1/5.10-android12-9/arm64-4096/"));
        check(KernelBundle.directory("6.6.102-16k-android15-8+","aarch64",16384).equals(
                "assets/amcp-kernel/1/6.6-android15-8/arm64-16384/"));
        rejects(()->KernelBundle.directory("6.6.1-4k-android15-8","aarch64",16384));
        rejects(()->KernelBundle.directory("6.6.1-android15-8","x86_64",4096));
        rejects(()->KernelBundle.directory("6.6.1-android15-8-../../a","aarch64",4096));
        rejects(()->KernelBundle.directory("6.6.1","aarch64",4096));
        byte[] elf = new byte[64];
        elf[0]=127; elf[1]=69; elf[2]=76; elf[3]=70; elf[4]=2; elf[5]=1; elf[16]=1; elf[18]=(byte)183;
        for (String mode : List.of("good","missing","damaged","wrongArch","index")) {
            byte[] second=elf.clone();
            if (mode.equals("wrongArch")) second[18]=62;
            String index=KernelBundle.digest(elf)+"\n"+KernelBundle.digest(second)+"\n";
            if (mode.equals("damaged")) second[22]=1;
            if (mode.equals("index")) index+="0";
            try (ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(file))) {
                entry(zip,dir+"sha256",index.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                entry(zip,dir+"amcp_session.ko",elf);
                if (!mode.equals("missing")) entry(zip,dir+"amcp_broker.ko",second);
            }
            try (ZipFile zip=new ZipFile(file.toFile())) {
                Step attempt=()->KernelBundle.verify(zip,dir);
                if (mode.equals("good")) attempt.run(); else rejects(attempt);
            }
        }
    }
    static final class Channel implements KernelControl.Transport {
        byte[] scope;
        long time;
        boolean armed;
        public void exchange(byte[] f) throws Exception {
            check(f.length==192);
            KernelRoot.validate(f);
            ByteBuffer frame=ByteBuffer.wrap(f).order(ByteOrder.nativeOrder());
            int op=frame.getInt(4);
            if(op==0) return;
            byte[] requested=Arrays.copyOfRange(f,16,48);
            if(op==1) { scope=requested; time=frame.getLong(8); armed=false; return; }
            if(!Arrays.equals(requested,scope)) throw new IOException();
            if(op==2) {
                check(f[64]=='a');
                Arrays.fill(f,48,64,(byte)7);
                armed=true;
                return;
            }
            if(!armed || f[48]!=7) throw new IOException();
            armed=false;
            frame.putLong(8,time);
            f[64]='a';
        }
    }
    private static void ticket(Path dir) throws Exception {
        long[] time={100_000};
        int[] steps={0};
        ActionBudget budget=new ActionBudget(()->time[0],dir);
        Router.Call handler=(name,args)->{
            if(name.equals("screen")) return new JSONObject().put("revision","a");
            check(args.getString("revision").equals("a"));
            steps[0]++;
            return new JSONObject().put("revision","b");
        };
        Channel transport=new Channel();
        KernelControl gate=new KernelControl(budget,handler,transport,"sample/1");
        KernelControl other=new KernelControl(budget,handler,transport,"sample/2");
        JSONObject args=new JSONObject().put("package","com.example.app");
        String token=gate.invoke("screen",args).getString("revision");
        check(token.equals("07".repeat(16)));
        args.put("revision",token);
        time[0]+=3000;
        rejects(()->other.invoke("click",args));
        check(steps[0]==0);
        check(!gate.invoke("click",args).has("revision"));
        time[0]+=4000;
        rejects(()->gate.invoke("click",args));
        gate.invoke("screen",args);
        time[0]+=45000;
        try { gate.invoke("input",args); throw new AssertionError("expired kernel ticket"); }
        catch (NavigationFailure expected) {
            check(expected.code == NavigationFailure.Code.STALE_REVISION);
        }
        check(steps[0]==1);
        rejects(()->KernelRoot.validate(new byte[193]));
        rejects(()->KernelRoot.validate(new byte[192]));
        rejects(()->KernelRoot.validate(ByteBuffer.allocate(192).order(ByteOrder.nativeOrder())
                .putInt(1).putInt(7).array()));
    }
    private static void unavailablePage(Path dir) throws Exception {
        long[] now={200_000};
        int[] read={0};
        int[] mutations={0};
        var transport=new Channel();
        var budget=new ActionBudget(()->now[0],dir);
        Router.Call handler=(name,args)->{
            if (!"screen".equals(name)) {
                mutations[0]++;
                throw new AssertionError("non-actionable page reached a mutation");
            }
            return switch (read[0]++) {
                case 0, 7 -> new JSONObject().put("revision","a");
                case 1 -> new JSONObject().put("pageState","no_controls").put("revision","a");
                case 2 -> new JSONObject().put("pageState","waiting_for_window");
                case 3 -> new JSONObject().put("pageState","waiting_for_results").put("revision","a");
                case 4 -> new JSONObject().put("pageState","ambiguous").put("revision","a");
                case 5 -> new JSONObject().put("pageState","unstable").put("ready",true).put("revision","a");
                default -> new JSONObject().put("ready",false).put("revision","a");
            };
        };
        var gate=new KernelControl(budget,handler,transport,"sample/1");
        var args=new JSONObject().put("package","com.example.app");
        String oldTicket=gate.invoke("screen",args).getString("revision");
        for (int i=0;i<6;i++) {
            now[0]+=3000;
            JSONObject page=gate.invoke("screen",args);
            check(!transport.armed && !page.has("revision"));
            check("NEED_READ".equals(page.getString("navigationState")));
            check("lkm".equals(page.getString("backend")));
            rejects(()->gate.invoke("click",new JSONObject(args.toString()).put("revision",oldTicket)));
        }
        check(mutations[0]==0);
        now[0]+=3000;
        JSONObject recovered=gate.invoke("screen",args);
        check(transport.armed && recovered.has("revision"));
        check("READY".equals(recovered.getString("navigationState")));
    }

    private static void stableReads() throws Exception {
        String[] frames={null,"a",null,"a","a"};
        check("a".equals(StableRead.pair(5, i -> frames[i])));
        check(StableRead.pair(4, i -> frames[i]) == null);
        check(StableRead.pair(2, i -> null) == null);
        rejects(() -> StableRead.pair(4, i -> i==0 ? "a" : "b"));
        rejects(() -> StableRead.pair(3, i -> { throw new IllegalStateException("ambiguous"); }));
        rejects(() -> StableRead.pair(7, i -> "a"));
        Thread.currentThread().interrupt();
        try {
            StableRead.pair(2, i -> { throw new AssertionError("sample after interruption"); });
            throw new AssertionError("interruption ignored");
        } catch (InterruptedException expected) {
            Thread.interrupted();
        }
    }

    public static void main(String[] args) throws Exception {
        stableReads();
        Path temp=Files.createTempDirectory("amcp-test");
        try {
            bundle(temp.resolve("fake.apk"));
            ticket(temp);
            unavailablePage(temp);
        } finally {
            try(var files=Files.list(temp)) { for(Path file:files.toList()) Files.delete(file); }
            Files.delete(temp);
        }
        System.out.println("Kernel bundle and dispatch checks passed");
    }
}
