package dev.nativepicker.coloros;

import de.robv.android.xposed.RepairTest;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;

public final class QueueTest {
    private static RepairQueue reopen(RepairTest app, File file) throws Exception {
        return new RepairQueue(file, new RecentImages(app.getContentResolver()));
    }

    public static void run() throws Exception {
        RepairTest app = new RepairTest();
        File file = new File(app.dir, "progress");
        long now = app.now;
        // 同一个变更序号跨多页。进程退出时只留下一个真实的进度文件。
        RepairQueue.Tick first = reopen(app,file).step("A",1,now);
        assert first.more && first.result.checked==32 && first.pending==1;
        assert Arrays.equals(first.result.request,new long[]{71});
        byte[] saved = Files.readAllBytes(file.toPath());
        assert !new String(saved, "ISO-8859-1").contains(app.dir.toString());
        app.known.add(71L);
        app.unavailable=true;
        try {
            reopen(app,file).step("A",1,now+1000);
            throw new AssertionError("null gallery query should not advance the cursor");
        } catch (IllegalStateException expected) {
            assert Arrays.equals(saved,Files.readAllBytes(file.toPath()));
        }
        app.unavailable=false;
        app.visited.clear();
        // 中途发布一张新图。重启后先查变化，继续旧页，不能从头扫描。
        RepairQueue q = reopen(app,file);
        RepairQueue.Tick delta = q.step("A",2,now+2000);
        assert "changes".equals(delta.kind) && delta.result.checked==1 && delta.more;
        assert Arrays.equals(delta.result.request,new long[]{73});
        app.known.add(73L);
        assert q.step("A",2,now+4000).result.checked==32;
        RepairQueue.Tick end = q.step("A",2,now+5000);
        assert !end.more && end.result.checked==8;
        assert Arrays.equals(end.result.request,new long[]{1});
        assert app.visited.size()==41 && new HashSet<>(app.visited).size()==41;
        assert app.visited.get(0)==73L && app.visited.get(1)==40L && !app.visited.contains(74L);
        File moved = new File(app.files.get(7L));
        assert moved.getName().equals("moved.png") && !moved.exists();
        Files.write(moved.toPath(),new byte[]{1});
        // 模拟同步提交后进程立即死亡。到期必须复核，成功项不再请求，失败项保留。
        RepairQueue.Tick retry = reopen(app,file).step("A",2,now+12000);
        assert retry.result.confirmed==2 && Arrays.equals(retry.result.request,new long[]{7,1});
        assert retry.nextRetry==now+42000 && !retry.more;
        assert reopen(app,file).step("A",2,now+20000).result==null;
        app.known.add(1L);
        app.known.add(7L);
        assert reopen(app,file).step("A",2,now+42000).result.confirmed==2;
        assert app.visited.size()==41;
        // 第 31 天即使仍待复核也必须丢弃，空闲时不再分页。
        RepairQueue.Tick expired = reopen(app,file).step("A",2,now+31L*86400000);
        assert expired.pending==0 && expired.result==null && !expired.more;
        assert app.visited.size()==41;
        // 媒体库身份变化、变更代次回退和断点损坏都应重建快照。
        assert "history".equals(reopen(app,file).step("B",2,now).kind);
        assert "history".equals(reopen(app,file).step("B",1,now).kind);
        Files.write(file.toPath(),Arrays.copyOf(saved, saved.length-1));
        assert "history".equals(reopen(app,file).step("A",1,now).kind);
        assert app.open.get()==0;
        System.out.println("PASS: persisted cursor, null query rollback, 30-day cutoff, overlapping generations, "
                + "new changes, verification and retry, expiry, database replacement and corrupt checkpoint");
    }
}
