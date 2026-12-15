package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.Takeover;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

import static java.nio.charset.StandardCharsets.US_ASCII;

/** Command dispatch for --lkm. Only the broker holds the Android page revision between calls. */
final class KernelControl implements Router.Call {
    static final int ABI = 1, SIZE = 192, SCOPE = 16, TICKET = 48, REVISION = 64;
    private static final int PING = 0, SCREEN = 1, PRESENT = 2;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ActionBudget budget;
    private final Router.Call android;
    private final Transport transport;
    private final String channel;

    interface Transport { void exchange(byte[] frame) throws Exception; }

    KernelControl(ActionBudget budget, Router.Call android, Transport transport, String channel) throws Exception {
        this.channel = channel;
        this.budget = budget;
        this.android = android;
        this.transport = transport;
        exchange(PING, new byte[32], 0, null, null);
    }

    private static String hex(byte[] data, int start, int length) {
        StringBuilder out = new StringBuilder(length * 2);
        for (int i=start; i<start+length; i++)
            out.append(Character.forDigit((data[i] & 255) >> 4,16)).append(Character.forDigit(data[i] & 15,16));
        return out.toString();
    }

    private ByteBuffer exchange(int op, byte[] scope, long at, String ticket, String revision) throws Exception {
        ByteBuffer frame = ByteBuffer.allocate(SIZE).order(ByteOrder.nativeOrder());
        frame.putInt(ABI).putInt(op).putLong(at).put(scope);
        if (ticket != null) {
            if (!ticket.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("请先重新读屏");
            for (int i = 0; i < 32; i += 2)
                frame.put((byte)Integer.parseInt(ticket.substring(i,i+2),16));
        }
        if (revision != null) {
            if (!revision.matches("[0-9a-f.-]{1,127}")) throw new IllegalStateException("页面版本格式无效");
            frame.position(REVISION);
            frame.put(revision.getBytes(US_ASCII));
        }
        try { transport.exchange(frame.array()); }
        catch (Exception e) {
            throw new IllegalStateException("内核控制请求未获确认，请检查模块状态并重新读屏",e);
        }
        if (frame.getInt(0) != ABI || frame.getInt(4) != op
                || !Arrays.equals(scope, Arrays.copyOfRange(frame.array(),SCOPE,TICKET)))
            throw new IllegalStateException("内核响应与请求不一致，操作已中止");
        return frame;
    }

    @Override public JSONObject invoke(String name, JSONObject args) throws Exception {
        if (!busy.compareAndSet(false,true)) throw new NavigationFailure(NavigationFailure.Code.CONTROL_BUSY);
        try {
            String pkg = args.getString("package");
            byte[] scope = MessageDigest.getInstance("SHA-256")
                    .digest((channel + "/" + pkg + "/" + Takeover.epoch()).getBytes(US_ASCII));
            if (name.equals("screen")) {
                long at = budget.take(pkg,ActionBudget.Kind.READ,-1);
                exchange(SCREEN,scope,at,null,null);
                JSONObject page = android.invoke(name,args);
                String state = page.optString("pageState");
                // A visible window is not necessarily an actionable page. Keep a
                // negative read result intact, but never forward even a stale
                // adapter revision to the kernel as a page presentation.
                if (Boolean.FALSE.equals(page.opt("ready")) || "no_controls".equals(state)
                        || "waiting_for_window".equals(state)) {
                    page.remove("revision");
                    return page.put("navigationState","NEED_READ").put("backend","lkm");
                }
                ByteBuffer result = exchange(PRESENT,scope,0,null,page.getString("revision"));
                String ticket = hex(result.array(),TICKET,16);
                if (ticket.equals("0".repeat(32))) throw new IllegalStateException("内核未签发操作凭证");
                return page.put("revision",ticket).put("navigationState","READY").put("backend","lkm");
            }
            int op = switch (name) {
                case "click" -> 3;
                case "input" -> 4;
                case "scroll" -> 5;
                case "back" -> 6;
                default -> throw new IllegalArgumentException("不支持该内核控制命令");
            };
            ByteBuffer accepted = exchange(op,scope,0,args.getString("revision"),null);
            int end = REVISION;
            while (end < SIZE && accepted.get(end) != 0) end++;
            long at = accepted.getLong(8);
            if (end == SIZE || end == REVISION || at <= 0 || at > budget.now())
                throw new IllegalStateException("内核响应无效，请重新读屏");
            if (budget.now()-at >= 45_000)
                throw new NavigationFailure(NavigationFailure.Code.STALE_REVISION);
            String revision = new String(accepted.array(),REVISION,end-REVISION,US_ASCII);
            budget.take(pkg,ActionBudget.Kind.STEP,at);
            JSONObject original = new JSONObject(args.toString()).put("revision",revision);
            JSONObject result = android.invoke(name,original);
            result.remove("revision");
            return result.put("navigationState","VERIFY").put("backend","lkm");
        } finally { busy.set(false); }
    }
}
