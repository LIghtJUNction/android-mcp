// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import java.io.*;
import java.util.concurrent.*;

final class SurfaceState {
    static String run(String... args)throws Exception {
        return runWithin(2200,args);
    }
    static String runWithin(long timeoutMs,String... args)throws Exception {
        Process p=new ProcessBuilder(args).redirectErrorStream(true).start();
        var timer=Executors.newSingleThreadScheduledExecutor();
        try(var stream=p.getInputStream()){
            timer.schedule(p::destroyForcibly,timeoutMs,TimeUnit.MILLISECONDS);
            byte[] bytes=stream.readNBytes(1500001);
            if(bytes.length>1500000||!p.waitFor(300,TimeUnit.MILLISECONDS)||p.exitValue()!=0)
                throw new IOException("inspection unavailable");
            return new String(bytes,java.nio.charset.StandardCharsets.UTF_8);
        }finally{timer.shutdownNow();p.destroy();}
    }
    static String top(int id,String pkg)throws Exception{
        if(id<=0)throw new IllegalArgumentException();
        boolean here=false;
        for(String line:run("/system/bin/dumpsys","activity","activities",pkg).split("\n")){
            String s=line.trim();
            if(s.startsWith("Display #"))here=s.startsWith("Display #"+id+" ");
            if(here&&s.startsWith("topResumedActivity=ActivityRecord{")){
                String[] parts=s.split(" +");
                if(parts.length>=4&&parts[1].equals("u0")&&parts[2].startsWith(pkg+"/"))return parts[2];
                break;
            }
        }
        throw new IOException("window changed");
    }
}
