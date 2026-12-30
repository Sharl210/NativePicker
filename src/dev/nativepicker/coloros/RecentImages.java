package dev.nativepicker.coloros;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import static dev.nativepicker.coloros.RepairProgress.*;

/** 一次只比较一页。先存差集和下一页位置，再让相册按 ID 补收。 */
final class RecentImages {
    static final Uri IMAGES = Uri.parse("content://media/external_primary/images/media");
    private static final String PROVIDER = "content://com.oplus.gallery.database.provider.gallery/";
    private static final Uri LOCAL = Uri.parse(PROVIDER + "local_media");
    private static final Uri DELETED = Uri.parse(PROVIDER + "picker_deleted_media");
    private static final String FILTER = "date_added >= ? AND is_pending=0 AND is_trashed=0"
            + " AND _size>0 AND width>0 AND height>0";
    private static final String[] FIELDS = {"_id", "_data", "_size", "date_added"};
    private final ContentResolver resolver;
    private final Method queryWithArgs;

    RecentImages(ContentResolver resolver) throws NoSuchMethodException {
        this.resolver = resolver;
        // 构建沿用旧编译桩，运行时调用 API 26 的公开 Bundle 查询接口。
        queryWithArgs = ContentResolver.class.getMethod("query", Uri.class, String[].class,
                Bundle.class, CancellationSignal.class);
    }

    static final class Row {
        final long id, added, size;
        final String path;
        Row(Cursor c) {
            id = c.getLong(0);
            path = c.getString(1);
            size = c.getLong(2);
            added = c.getLong(3);
        }
        boolean eligible() {
            return id > 0 && path != null && path.startsWith("/") && !path.contains("/.")
                && !path.contains("/Android/data/") && !path.contains("/Android/obb/");
        }
    }

    static final class Result {
        int checked, confirmed;
        long[] request = new long[0];
    }

    /** 固定每段的代次上下界，用严格递减的 ID 分页。同代次批量写入不会越页漏查。 */
    Result page(RepairProgress state, Page page, long now) throws ReflectiveOperationException {
        long since = now / 1000L - WINDOW;
        Bundle args = new Bundle();
        args.putString("android:query-arg-sql-selection", FILTER
                + " AND generation_modified>? AND generation_modified<=? AND _id<?");
        args.putStringArray("android:query-arg-sql-selection-args", new String[]{
                Long.toString(since),Long.toString(page.after),
                Long.toString(page.through),Long.toString(page.beforeId)});
        args.putString("android:query-arg-sql-sort-order", "_id DESC");
        args.putString("android:query-arg-sql-limit", Integer.toString(BATCH));
        Map<Long, Row> batch = new LinkedHashMap<>();
        Result result = new Result();
        long before = page.beforeId;
        try (Cursor c = require((Cursor) queryWithArgs.invoke(resolver, IMAGES, FIELDS, args, null))) {
            while (result.checked < BATCH && c.moveToNext()) {
                Row row = new Row(c);
                if (row.id >= before || row.id <= 0) throw new IllegalStateException("unexpected order");
                before = row.id;
                result.checked++;
                if (row.added >= since && row.eligible()) batch.put(row.id, row);
            }
        }
        compare(state, batch, result, since, now);
        if (result.checked == BATCH) state.pages.addLast(new Page(page.after, page.through, before));
        return result;
    }

    Result verify(RepairProgress state, long now) {
        long since = now / 1000L - WINDOW;
        ArrayList<String> due = new ArrayList<>();
        for (Map.Entry<Long, Retry> e : state.retries.entrySet()) {
            if (e.getValue().due <= now) due.add(e.getKey().toString());
            if (due.size() == BATCH) break;
        }
        Result result = new Result();
        if (due.isEmpty()) return result;
        Map<Long, Row> batch = byIds(due, since);
        result.checked = due.size();
        for (String key : due) {
            long id = Long.parseLong(key);
            if (!batch.containsKey(id)) state.retries.remove(id);
        }
        compare(state, batch, result, since, now);
        return result;
    }

    private Map<Long, Row> byIds(ArrayList<String> ids, long since) {
        String selection = FILTER + " AND _id IN " + slots(ids.size());
        String[] args = new String[1 + ids.size()];
        args[0] = Long.toString(since);
        for (int i=0; i<ids.size(); i++) args[i+1] = ids.get(i);
        Map<Long, Row> rows = new LinkedHashMap<>();
        try (Cursor c = require(resolver.query(IMAGES, FIELDS, selection, args, null))) {
            while (c.moveToNext()) {
                Row row = new Row(c);
                if (row.added >= since && row.eligible()) rows.put(row.id, row);
            }
        }
        return rows;
    }

    private void compare(RepairProgress state, Map<Long, Row> batch, Result result, long since, long now) {
        if (batch.isEmpty()) return;
        String slots = slots(batch.size());
        String[] ids = new String[batch.size()];
        String[] args = new String[2 * batch.size()];
        int n = 0;
        for (Row row : batch.values()) {
            args[n] = ids[n] = Long.toString(row.id);
            args[n + ids.length] = row.path;
            n++;
        }
        Set<Long> known = new HashSet<>();
        Set<String> paths = new HashSet<>();
        // 用普通 local_media，包括已有的失效、回收站等记录，不强行恢复。
        try (Cursor c = require(resolver.query(LOCAL, new String[]{"media_id", "_data"},
                "(media_id IN " + slots + " OR _data IN " + slots + ")", args, null))) {
            while (c.moveToNext()) {
                known.add(c.getLong(0));
                String path = c.getString(1);
                if (path != null) paths.add(path.toLowerCase(Locale.ROOT));
            }
        }
        ArrayList<String> missing = new ArrayList<>();
        for (Row row : batch.values()) {
            if (known.contains(row.id) || paths.contains(row.path.toLowerCase(Locale.ROOT))) {
                if (state.retries.remove(row.id) != null) result.confirmed++;
            } else {
                Retry retry = state.retries.get(row.id);
                if (retry == null || retry.due <= now) missing.add(Long.toString(row.id));
            }
        }
        if (missing.isEmpty()) return;
        try (Cursor c = require(resolver.query(DELETED, new String[]{"media_id"},
                "media_id IN " + slots, ids, null))) {
            while (c.moveToNext()) {
                long id = c.getLong(0);
                missing.remove(Long.toString(id));
                state.retries.remove(id);
            }
        }
        if (missing.isEmpty()) return;
        Map<Long, Row> fresh = byIds(missing, since);
        ArrayList<Long> requests = new ArrayList<>();
        for (String key : missing) {
            long id = Long.parseLong(key);
            Row row = fresh.get(id);
            if (row == null) {
                state.retries.remove(id);
                continue;
            }
            File file = new File(row.path);
            if (hidden(file)) {
                state.retries.remove(id);
                continue;
            }
            // 文件还在变化、暂不可读或本次只提交了请求时，保留待复核项。
            state.defer(id, row.added, now);
            if (row.path.equals(batch.get(id).path) && row.size > 0
                    && file.isFile() && file.length() == row.size) requests.add(id);
        }
        result.request = new long[requests.size()];
        for (int i=0; i<requests.size(); i++) result.request[i] = requests.get(i);
    }

    private static boolean hidden(File file) {
        for (File dir=file.getParentFile(); dir!=null; dir=dir.getParentFile()) {
            if (new File(dir, ".nomedia").exists()) return true;
        }
        return false;
    }

    private static String slots(int count) {
        return "(" + String.join(",", Collections.nCopies(count, "?")) + ")";
    }

    private static Cursor require(Cursor cursor) {
        if (cursor == null) throw new IllegalStateException("provider unavailable");
        return cursor;
    }
}
