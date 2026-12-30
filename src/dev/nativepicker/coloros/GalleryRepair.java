package dev.nativepicker.coloros;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.net.Uri;
import android.provider.MediaStore;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 每个相册主进程仅一个工作线程。离开主页不打断任务，也不主动拉起进程。 */
final class GalleryRepair implements Runnable {
    private static final String PACKAGE = "com.coloros.gallery3d";
    private static final long GAP = 2000;
    private final ClassLoader loader;
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
    private ScheduledFuture<?> alarm;
    private volatile Context app;
    private boolean disabled, observing, running, notified;
    private long cooldown;
    private int failures;
    private RepairQueue queue;

    private GalleryRepair(ClassLoader loader) {
        this.loader = loader;
        worker.setRemoveOnCancelPolicy(true);
        worker.setKeepAliveTime(30, TimeUnit.SECONDS);
        worker.allowCoreThreadTimeOut(true);
    }

    static void install(ClassLoader loader) {
        final GalleryRepair repair = new GalleryRepair(loader);
        try {
            XposedHelpers.findAndHookMethod("android.app.Instrumentation", loader,
                    "callApplicationOnCreate", Application.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()) repair.attach(p.args[0], 1500);
                }
            });
            log("process hook registered");
        } catch (RuntimeException | LinkageError e) {
            report("process hook", e);
        }
        XposedHelpers.findAndHookMethod("com.coloros.gallery3d.app.MainActivity", loader,
                "onResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (!p.hasThrowable()) repair.attach(p.thisObject, 450);
            }
        });
    }

    private void attach(Object owner, long delay) {
        try {
            if (!(owner instanceof Context)) return;
            Context context = ((Context) owner).getApplicationContext();
            if (context == null || !PACKAGE.equals(context.getPackageName())) return;
            app = context;
            signal(delay);
        } catch (RuntimeException | LinkageError e) {
            report("schedule", e);
        }
    }

    // UI 和 Binder 回调不做查询。已有的较早任务保留，密集通知合并为一次。
    private synchronized void signal(long delay) {
        if (disabled) return;
        if (running) {
            notified = true;
            return;
        }
        long wait = Math.max(delay, TimeUnit.NANOSECONDS.toMillis(cooldown - System.nanoTime()));
        if (alarm != null && !alarm.isDone()) {
            if (alarm.getDelay(TimeUnit.MILLISECONDS) <= wait) return;
            if (!alarm.cancel(false)) return;
        }
        alarm = worker.schedule(this, wait, TimeUnit.MILLISECONDS);
    }

    @Override public void run() {
        synchronized (this) {
            if (disabled) return;
            running = true;
            notified = false;
            alarm = null;
        }
        long wait = Long.MAX_VALUE;
        boolean stop = false;
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            if (queue == null) {
                PackageInfo info = app.getPackageManager().getPackageInfo(PACKAGE, 0);
                if (info.versionCode != 170310170 || !"17.31.17".equals(info.versionName)) {
                    log("unsupported gallery version");
                    stop = true;
                    return;
                }
            }
            if (app.checkCallingOrSelfPermission("android.permission.READ_MEDIA_IMAGES")
                    != PackageManager.PERMISSION_GRANTED) {
                log("waiting for gallery image permission");
                wait = 60000;
                return;
            }
            if (!observing) {
                app.getContentResolver().registerContentObserver(
                        Uri.parse("content://media/external/images/media"), true,
                        new ContentObserver(null) {
                            @Override public void onChange(boolean self) { signal(750); }
                        });
                observing = true;
            }
            if (queue == null) {
                // 用相册私有的非备份目录。编译桩早于 API 21。
                File dir = (File) Context.class.getMethod("getNoBackupFilesDir").invoke(app);
                if (dir == null) throw new IllegalStateException("storage unavailable");
                queue = new RepairQueue(new File(dir, "dev.nativepicker.coloros-v3.bin"),
                        new RecentImages(app.getContentResolver()));
            }
            String identity = identity(app);
            long current = ((Number) MediaStore.class.getMethod("getGeneration",
                    Context.class, String.class).invoke(null, app, "external_primary")).longValue();
            if (current < 0) throw new IllegalStateException("media not ready");
            long now = System.currentTimeMillis();
            RepairQueue.Tick tick = queue.step(identity, current, now);
            if (tick.result != null) {
                RecentImages.Result result = tick.result;
                if (result.request.length > 0) submit(result.request);
                log(tick.kind + " checked=" + result.checked + " submitted=" + result.request.length
                        + " confirmed=" + result.confirmed + " more=" + tick.more
                        + " pending=" + tick.pending);
            }
            failures = 0;
            // 无历史任务、无到期复查时，等待图片变更或下一次进入相册。
            wait = tick.more ? GAP : tick.nextRetry == Long.MAX_VALUE ? Long.MAX_VALUE
                    : Math.max(GAP, tick.nextRetry - System.currentTimeMillis());
        } catch (NoSuchMethodException | ClassNotFoundException | IllegalAccessException | LinkageError e) {
            report("interface", e);
            stop = true;
        } catch (Exception e) {
            report("batch", e instanceof InvocationTargetException && e.getCause() != null
                    ? e.getCause() : e);
            wait = Math.min(60000L, GAP << Math.min(5, failures++));
        } finally {
            synchronized (this) {
                running = false;
                disabled = stop;
                cooldown = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(GAP);
                if (notified) wait = Math.min(wait, GAP);
                if (!stop && wait != Long.MAX_VALUE) signal(wait);
            }
        }
    }

    private static String identity(Context context) throws Exception {
        String version = MediaStore.getVersion(context);
        if (version == null || version.isEmpty()) throw new IllegalStateException("media not mounted");
        File db = context.getDatabasePath("gallery.db");
        BasicFileAttributes attrs = Files.readAttributes(db.toPath(), BasicFileAttributes.class);
        if (!attrs.isRegularFile() || attrs.size() == 0) throw new IllegalStateException("gallery not ready");
        // 文件替换时重建进度，普通 WAL 更新不会改变文件标识。
        Object key = attrs.fileKey();
        return version + "/" + (key == null ? "gallery" : key.toString());
    }

    private void submit(long[] ids) throws ReflectiveOperationException {
        Class<?> api = loader.loadClass("com.oplus.gallery.business_lib.api.IMediaDBSyncDM");
        Method get = loader.loadClass("com.oplus.aiunit.vision.tu5").getMethod("f");
        Method sync = api.getMethod("j", long[].class);
        if (!api.isInterface() || !Modifier.isStatic(get.getModifiers())
                || get.getReturnType() != api || Modifier.isStatic(sync.getModifiers())
                || sync.getReturnType() != void.class) throw new NoSuchMethodException();
        Object target = get.invoke(null);
        if (!api.isInstance(target)) throw new IllegalStateException("sync not ready");
        sync.invoke(target, (Object) ids);
    }

    private static void report(String step, Throwable error) {
        log("failed " + step + " " + error.getClass().getName());
    }

    static void log(String text) { XposedBridge.log("[NativePicker] repair " + text); }
}
