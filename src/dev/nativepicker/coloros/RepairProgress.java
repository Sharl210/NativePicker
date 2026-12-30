package dev.nativepicker.coloros;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/** 仅由相册主进程的单个工作线程读写。文件中不保存图片路径、文件名或内容。 */
final class RepairProgress {
    private static final int FORMAT = 0x4e500301;
    static final int BATCH = 32;
    static final long WINDOW = 30L * 86400L;
    // 首次复核、短期重试、持续失败后的低频重试，过期时移除。
    private static final long[] DELAY = {6, 30, 120, 600, 3600, 21600};

    static final class Page {
        final long after, through, beforeId;
        Page(long after, long through, long beforeId) {
            this.after = after;
            this.through = through;
            this.beforeId = beforeId;
        }
    }

    static final class Retry {
        final long added, due;
        final int step;
        Retry(long added, long due, int step) {
            this.added = added;
            this.due = due;
            this.step = step;
        }
    }

    final String identity;
    // 已纳入检查的代次上界。未处理完的区间和待复核 ID 与它一起原子保存。
    long generation = -1;
    final ArrayDeque<Page> pages = new ArrayDeque<>();
    final LinkedHashMap<Long, Retry> retries = new LinkedHashMap<>();

    private RepairProgress(String identity) { this.identity = identity; }

    void defer(long id, long added, long now) {
        Retry prev = retries.remove(id);
        int step = prev == null ? 0 : Math.min(prev.step + 1, DELAY.length - 1);
        retries.put(id, new Retry(added, now + DELAY[step] * 1000L, step));
    }

    long nextRetry() {
        long min = Long.MAX_VALUE;
        for (Retry r : retries.values()) min = Math.min(min, r.due);
        return min;
    }

    static RepairProgress read(File file, String identity, long current) throws IOException {
        RepairProgress p = new RepairProgress(identity);
        if (!file.exists()) return p;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != FORMAT || !identity.equals(in.readUTF())) return p;
            long generation = in.readLong();
            if (generation < 0 || generation > current) return p;
            p.generation = generation;
            int pages = in.readInt();
            if (pages < 0 || pages > file.length() / 24) throw new EOFException();
            for (int i=0; i<pages; ++i) {
                Page page = new Page(in.readLong(), in.readLong(), in.readLong());
                if (page.after < -1 || page.after >= page.through || page.through > generation
                        || page.beforeId <= 0) throw new EOFException();
                p.pages.addLast(page);
            }
            int retries = in.readInt();
            if (retries < 0 || retries > file.length() / 28) throw new EOFException();
            for (int i=0; i<retries; ++i) {
                long id = in.readLong();
                Retry retry = new Retry(in.readLong(), in.readLong(), in.readInt());
                if (id <= 0 || retry.step < 0 || retry.step >= DELAY.length) throw new EOFException();
                p.retries.put(id, retry);
            }
            if (in.readInt() != FORMAT || in.read() != -1) throw new EOFException();
            return p;
        } catch (EOFException | java.io.UTFDataFormatException corrupt) {
            GalleryRepair.log("invalid checkpoint, starting a new comparison");
            return new RepairProgress(identity);
        }
    }

    void save(File file) throws IOException {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (FileOutputStream raw = new FileOutputStream(tmp);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw))) {
            out.writeInt(FORMAT);
            out.writeUTF(identity);
            out.writeLong(generation);
            out.writeInt(pages.size());
            for (Page page : pages) {
                out.writeLong(page.after);
                out.writeLong(page.through);
                out.writeLong(page.beforeId);
            }
            out.writeInt(retries.size());
            for (Map.Entry<Long, Retry> row : retries.entrySet()) {
                Retry retry = row.getValue();
                out.writeLong(row.getKey());
                out.writeLong(retry.added);
                out.writeLong(retry.due);
                out.writeInt(retry.step);
            }
            out.writeInt(FORMAT);
            out.flush();
            raw.getFD().sync();
        }
        if (!tmp.renameTo(file)) throw new IOException("checkpoint rename failed");
    }
}
