package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.AccessTools;
import io.github.lightjunction.androidmcp.core.control.ControlLink;
import io.github.lightjunction.androidmcp.core.control.GuideTools;
import io.github.lightjunction.androidmcp.core.control.Takeover;
import android.content.Context;
import io.github.lightjunction.androidmcp.sensors.LocationControl;
import io.github.lightjunction.androidmcp.sensors.SensorTools;
import io.github.lightjunction.androidmcp.sensors.ShellContext;
import io.github.lightjunction.androidmcp.sensors.VirtualCamera;
import android.os.*;
import java.io.*;
import org.json.JSONObject;

public final class Main {
    public static void main(String[] args) throws Exception {
        if (android.os.Process.myUid() != 2000) throw new IllegalStateException("需要 Android shell");
        Looper.prepareMainLooper();
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object runtime = thread.getMethod("systemMain").invoke(null);
        Context system = (Context) thread.getMethod("getSystemContext").invoke(runtime);
        Context shell = system.createPackageContext("com.android.shell", 0);
        if (Build.VERSION.SDK_INT >= 31) {
            Class<?> init = Class.forName("android.media.MediaFrameworkPlatformInitializer");
            Class<?> manager = Class.forName("android.media.MediaServiceManager");
            if (init.getMethod("getMediaServiceManager").invoke(null) == null)
                init.getMethod("setMediaServiceManager", manager).invoke(null, manager.getConstructor().newInstance());
        }
        boolean http = java.util.Arrays.asList(args).contains("--http");
        String selected = AppEndpoints.selected(args);
        PluginEnvironment.configure(args,http);
        Router router = new Router();
        Takeover control = new Takeover(shell);
        KernelPages.attach(control);
        ScreenLease lease = new ScreenLease(shell);
        router.onToolCall((name, params) -> {
            control.begin(name,params);
            lease.touch(name);
        });
        boolean requireKernel = java.util.Arrays.asList(args).contains("--lkm");
        Router.Call ordinary = new ScreenGuard(ActionBudget.device(), control::accessibility, null, java.util.Set.of());
        router.add("accessibility", AccessTools.catalog(), new Router.Call() {
            private volatile KernelControl kernel;
            public JSONObject invoke(String name, JSONObject params) throws Exception {
                if (!requireKernel && !KernelRoot.selected()) return ordinary.invoke(name,params);
                if (kernel == null) synchronized (this) {
                    if (kernel == null) kernel = KernelControl.open(ActionBudget.device(),control::accessibility);
                }
                return kernel.invoke(name,params);
            }
        });
        router.apps = new AppEndpoints(router, pkg -> ControlLink.call("access-enabled",
                new JSONObject().put("package", pkg).toString()).getBoolean("enabled"));
        if (selected != null) {
            // A dedicated process does not initialize plugins or expose the full service.
            serve(router.apps.bind(selected), http);
            return;
        }
        router.add("takeover",control.tools(),control::call);
        router.add("guide",GuideTools.catalog(),control::guide);
        if (Build.VERSION.SDK_INT >= 31) {
            Context sensors = ShellContext.create(runtime,shell);
            var locations = SensorTools.location(io.github.lightjunction.androidmcp.core.Schema::tool);
            var cameras = SensorTools.camera(io.github.lightjunction.androidmcp.core.Schema::tool);
            var location = new LocationControl(sensors,control::location,Takeover::check);
            var camera = new VirtualCamera(sensors,control::sensorGrant);
            router.add("location",locations,(name,params) -> {
                SensorTools.validate(locations,name,params);
                return location.call(name,params);
            });
            router.add("virtual_camera",cameras,(name,params) -> {
                SensorTools.validate(cameras,name,params);
                return camera.call(name,params);
            });
            Runtime.getRuntime().addShutdownHook(new Thread(camera::close));
        }
        try {
            PluginManager manager = new PluginManager(shell, system, args);
            router.plugins = manager::active;
            for (String arg : args) {
                if (arg.startsWith("--aliases="))
                    router.enableAliases(java.util.Set.of(arg.substring("--aliases=".length()).split(",")));
            }
            router.add("plugin", manager.tools(), manager::call);
        } catch (Exception | LinkageError failure) {
            System.err.println("Plugin startup failed: " + failure.getClass().getSimpleName()
                    + ". Check the ZIP file, digest, group and API version.");
            System.exit(2);
            return;
        }
        serve(router, http);
    }

    private static void serve(Rpc.Handler handler, boolean http) throws Exception {
        if (http) {
            String token;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, "US-ASCII"))) {
                token = reader.readLine();
            }
            McpServer server = new McpServer(McpServer.PORT, token, handler, "android-mcp", Rpc.VERSION,
                    new io.github.lightjunction.androidmcp.core.control.PhoneConsent());
            server.start();
            Runtime.getRuntime().addShutdownHook(new Thread(server::close));
        } else startStdio(handler);
        Looper.loop();
    }

    private static void startStdio(Rpc.Handler handler) {
        new Thread(() -> {
            int code = 0;
            try {
                new Stdio(handler).run(new FileInputStream(FileDescriptor.in), new FileOutputStream(FileDescriptor.out));
            } catch (Exception failure) {
                failure.printStackTrace(System.err);
                code = 1;
            } finally { System.exit(code); }
        }, "android-mcp-stdio").start();
    }
}
