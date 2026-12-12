package io.github.lightjunction.androidmcp.core;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;

import static java.nio.charset.StandardCharsets.UTF_8;

/** One UTF-8 message per line. */
public final class Stdio {
    private final Rpc rpc;

    public Stdio(Rpc.Handler handler) {
        rpc = new Rpc(handler, "android-mcp", Rpc.VERSION, () -> false);
    }

    public void run(InputStream input, OutputStream output) throws Exception {
        BufferedInputStream in = new BufferedInputStream(input);
        byte[] line = new byte[Rpc.BODY_LIMIT];
        int n = 0;
        boolean oversized = false;
        for (int c; (c = in.read()) != -1;) {
            if (c != '\n') {
                if (n < line.length) line[n++] = (byte)c;
                else oversized = true;
                continue;
            }
            if (n == 0) continue;
            JSONObject reply = oversized ? Rpc.error(JSONObject.NULL, -32700, "Message too large")
                    : rpc.dispatch(ByteBuffer.wrap(line, 0, n));
            n = 0;
            oversized = false;
            if (reply == null) continue;
            output.write(reply.toString().getBytes(UTF_8));
            output.write('\n');
            output.flush();
        }
    }
}
