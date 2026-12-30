package dev.nativepicker.coloros;

import java.io.File;
import java.io.IOException;
import java.util.Iterator;
import static dev.nativepicker.coloros.RepairProgress.*;

/** 每次取一个任务，三类任务轮流优先，持续有新图时也会推进旧图。 */
final class RepairQueue {
    private final File file;
    private final RecentImages images;
    private int turn;

    RepairQueue(File file, RecentImages images) {
        this.file = file;
        this.images = images;
    }

    static final class Tick {
        String kind;
        RecentImages.Result result;
        boolean more;
        int pending;
        long nextRetry;
    }

    Tick step(String identity, long current, long now) throws IOException, ReflectiveOperationException {
        // 读入独立副本。查询、比对或写盘失败时，下一次仍能读到原来的断点。
        RepairProgress state = RepairProgress.read(file, identity, current);
        Tick tick = new Tick();
        int size = state.retries.size();
        for (Iterator<Retry> it = state.retries.values().iterator(); it.hasNext();) {
            if (it.next().added < now / 1000L - WINDOW) it.remove();
        }
        for (int i = 0; i < 3; i++) {
            int candidate = (turn + i) % 3;
            if (candidate == 0 && current > state.generation) {
                Page page = new Page(state.generation, current, Long.MAX_VALUE);
                tick.kind = state.generation == -1 ? "history" : "changes";
                tick.result = images.page(state, page, now);
                state.generation = current;
            } else if (candidate == 1 && state.nextRetry() <= now) {
                tick.kind = "verify";
                tick.result = images.verify(state, now);
            } else if (candidate == 2 && !state.pages.isEmpty()) {
                Page page = state.pages.removeFirst();
                tick.kind = page.after == -1 ? "history" : "continue";
                tick.result = images.page(state, page, now);
            } else {
                continue;
            }
            turn = (candidate + 1) % 3;
            break;
        }
        // 补同步调用之前先落盘。进程中途退出后，待复核的图片仍会被检查。
        if (tick.result != null || size != state.retries.size()) state.save(file);
        tick.more = !state.pages.isEmpty() || current > state.generation;
        tick.pending = state.retries.size();
        tick.nextRetry = state.nextRetry();
        return tick;
    }
}
