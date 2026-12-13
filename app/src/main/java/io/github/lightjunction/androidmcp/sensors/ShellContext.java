package io.github.lightjunction.androidmcp.sensors;

import android.app.Application;
import android.content.Context;
import android.os.Process;

/** app_process has no APK binding. Attribute sensor and content operations to the actual shell UID. */
public final class ShellContext {
    private ShellContext() {}

    private static final class ShellApp extends Application {
        ShellApp(Context shell) { attachBaseContext(shell); }
    }

    public static Context create(Object thread,Context shell) {
        String pkg = "com.android.shell";
        if (Process.myUid()!=2000 || shell.getApplicationInfo().uid!=Process.myUid()
                || !pkg.equals(shell.getPackageName())) throw new IllegalStateException("需要 Android shell");
        try {
            Class<?> impl = Class.forName("android.app.ContextImpl");
            var apk = impl.getDeclaredField("mPackageInfo");
            apk.setAccessible(true);
            var create = impl.getDeclaredMethod("createAppContext",thread.getClass(),apk.getType());
            create.setAccessible(true);
            Context context=(Context)create.invoke(null,thread,apk.get(shell));
            if (!pkg.equals(context.getOpPackageName()) || !pkg.equals(context.getAttributionSource().getPackageName()))
                return shell;
            // AppOps records through currentApplication as well as the per-call attribution source.
            var app = thread.getClass().getDeclaredField("mInitialApplication");
            app.setAccessible(true);
            var binding = thread.getClass().getDeclaredField("mBoundApplication");
            binding.setAccessible(true);
            if (binding.get(thread)==null) {
                var constructor = binding.getType().getDeclaredConstructor();
                constructor.setAccessible(true);
                Object data = constructor.newInstance();
                var info = binding.getType().getDeclaredField("appInfo");
                info.setAccessible(true);
                info.set(data,context.getApplicationInfo());
                binding.set(thread,data);
            }
            app.set(thread,new ShellApp(context));
            return context;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return shell;
        }
    }
}
