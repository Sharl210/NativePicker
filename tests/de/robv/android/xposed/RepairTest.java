package de.robv.android.xposed;

import android.app.Application;
import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import com.oplus.aiunit.vision.tu5;
import de.robv.android.xposed.XC_MethodHook.MethodHookParam;
import dev.nativepicker.coloros.QueueTest;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 运行真正的进程回调、调度器和分页逻辑。仅媒体服务和相册实现使用测试替身。 */
public final class RepairTest extends Application {
    public final PackageManager pm = new PackageManager();
    public final Map<Long, String> files = new HashMap<>();
    public final Map<Long, Long> generation = new ConcurrentHashMap<>();
    public final Map<Long, Long> added = new ConcurrentHashMap<>();
    public final Set<Long> known = Collections.newSetFromMap(new ConcurrentHashMap<Long,Boolean>());
    public final List<Long> visited = Collections.synchronizedList(new ArrayList<Long>());
    public final AtomicInteger open = new AtomicInteger();
    public final AtomicInteger pages = new AtomicInteger();
    public final File dir;
    public final long now = System.currentTimeMillis();
    private final LinkedBlockingQueue<long[]> calls = new LinkedBlockingQueue<>();
    private final Thread ui = Thread.currentThread();
    private volatile ContentObserver listener;
    private volatile boolean denied, background;
    public volatile boolean unavailable;

    public RepairTest() throws Exception {
        Path base = Files.createTempDirectory("gallery");
        dir = base.toFile();
        Files.write(base.resolve("gallery.db"), new byte[]{1});
        Files.createDirectories(base.resolve("hidden"));
        Files.createFile(base.resolve("hidden/.nomedia"));
        for (long id=1; id<=74; id++) {
            String folder = id==2 ? "hidden/" : id==3 ? ".private/" : "";
            Path path = base.resolve(folder + id + ".png");
            Files.createDirectories(path.getParent());
            if (id != 9) Files.write(path, new byte[]{1});
            files.put(id, path.toString());
            generation.put(id, id==73 ? 2L : 1L);
            added.put(id, now / 1000L - (id==74 ? 31L : id==1 ? 29L : 1L) * 86400L);
            if (id>=10 && id!=71 && id!=73 && id!=74) known.add(id);
        }
    }
    @Override public File getNoBackupFilesDir() { return dir; }
    @Override public File getDatabasePath(String name) { return new File(dir,name); }
    @Override public PackageManager getPackageManager() { return pm; }
    @Override public int checkCallingOrSelfPermission(String p) {
        assert p.equals("android.permission.READ_MEDIA_IMAGES");
        return denied ? -1 : 0;
    }
    @Override public ContentResolver getContentResolver() { return db; }

    private Cursor cursor(final List<Object[]> rows) {
        open.incrementAndGet();
        return new Cursor() {
            int pos=-1;
            public boolean moveToNext() { return ++pos < rows.size(); }
            public long getLong(int i) { return (Long)rows.get(pos)[i]; }
            public String getString(int i) { return (String)rows.get(pos)[i]; }
            public void close() { open.decrementAndGet(); }
        };
    }

    final ContentResolver db = new ContentResolver() {
        public void registerContentObserver(Uri uri, boolean descendants, ContentObserver observer) {
            assert descendants && uri.toString().equals("content://media/external/images/media");
            assert listener==null && Thread.currentThread()!=ui;
            listener=observer;
        }
        public Cursor query(Uri uri, String[] cols, Bundle b, CancellationSignal s) {
            String prefix = "android:query-arg-sql-";
            assert b.data.get(prefix+"limit").equals("32");
            return query(uri,cols,(String)b.data.get(prefix+"selection"),
                (String[])b.data.get(prefix+"selection-args"),(String)b.data.get(prefix+"sort-order"));
        }
        public Cursor query(Uri uri, String[] cols, String where, String[] args, String order) {
            assert !background || Thread.currentThread()!=ui;
            assert where.chars().filter(c -> c=='?').count()==args.length;
            List<Object[]> rows = new ArrayList<>();
            String name = uri.toString();
            if (name.equals("content://media/external_primary/images/media")) {
                assert where.contains("is_pending=0") && where.contains("is_trashed=0");
                assert where.contains("width>0") && where.contains("height>0") && where.contains("_size>0");
                assert where.contains("date_added >= ?");
                long since=Long.parseLong(args[0]);
                assert since >= now/1000L-30L*86400L;
                if (order != null) {
                    assert order.equals("_id DESC") && args.length==4;
                    assert where.contains("generation_modified>? AND generation_modified<=? AND _id<?");
                    pages.incrementAndGet();
                    for (long id=74; id>0 && rows.size()<32; id--) {
                        if (id >= Long.parseLong(args[3]) || added.get(id)<since
                                || generation.get(id)<=Long.parseLong(args[1])
                                || generation.get(id)>Long.parseLong(args[2])) continue;
                        visited.add(id);
                        rows.add(new Object[]{id,files.get(id),1L,added.get(id)});
                    }
                } else {
                    assert args.length <= 33 && where.contains("_id IN ");
                    for (int i=1; i<args.length; i++) {
                        long id=Long.parseLong(args[i]);
                        if (id==8 || added.get(id)<since) continue;
                        // 系统在第一次分页和按 ID 复查之间移动了文件，后续查询都应使用新路径。
                        if (id==7) files.put(id,new File(dir,"moved.png").getPath());
                        rows.add(new Object[]{id,files.get(id),id==6 ? 2L:1L,added.get(id)});
                    }
                }
            } else if (name.equals("content://com.oplus.gallery.database.provider.gallery/local_media")) {
                if (unavailable) return null;
                assert where.contains("media_id IN") && where.contains("_data IN") && args.length<=64;
                for (int i=0; i<args.length/2; i++) {
                    long id=Long.parseLong(args[i]);
                    assert args[i+args.length/2].equals(files.get(id));
                    if (known.contains(id)) rows.add(new Object[]{id,files.get(id)});
                    if (id==4) rows.add(new Object[]{404L,files.get(id)});
                }
            } else {
                assert name.equals("content://com.oplus.gallery.database.provider.gallery/picker_deleted_media");
                if (Arrays.asList(args).contains("5")) rows.add(new Object[]{5L});
            }
            return cursor(rows);
        }
    };

    static void run() throws Throwable {
        QueueTest.run();
        RepairTest home = new RepairTest();
        home.background=true;
        tu5.service = ids -> {
            assert Thread.currentThread()!=home.ui;
            for (long id : ids) assert home.known.add(id);
            home.calls.add(ids);
        };
        MethodHookParam p = new MethodHookParam();
        p.args=new Object[]{home};
        p.thisObject=home;
        home.denied=true;
        XposedHelpers.appCreated.afterHookedMethod(p);
        Thread.sleep(1800);
        assert home.pages.get()==0 && home.listener==null;
        home.denied=false;
        // 仅模拟主进程创建，不触发一次界面回调，必须自行跑完三页。
        XposedHelpers.appCreated.afterHookedMethod(p);
        assert home.pages.get()==0;
        assert Arrays.equals(home.calls.poll(5,TimeUnit.SECONDS),new long[]{71});
        long start=System.nanoTime();
        assert Arrays.equals(home.calls.poll(8,TimeUnit.SECONDS),new long[]{1});
        assert TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)>=3700;
        assert home.pages.get()==3 && home.visited.size()==72 && !home.visited.contains(74L);
        MediaStore.generation=2;
        for (int i=0; i<20; ++i) home.listener.onChange(false);
        assert Arrays.equals(home.calls.poll(8,TimeUnit.SECONDS),new long[]{73});
        XposedHelpers.resume.afterHookedMethod(p);
        Thread.sleep(2600);
        assert home.pages.get()==4 && home.calls.isEmpty() && home.open.get()==0;
        assert home.visited.size()==73;
        System.out.println("PASS: process without activity, automatic 32+32+8, spacing, permission gate, "
                + "coalesced image notification, no history restart on resume");
    }
}
