// SPDX-License-Identifier: GPL-2.0
import org.tnet.android.PendingExport;

public final class PendingExportTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        String document = "{\"format\":\"tunandroid\",\"key\":\"test fixture\"}";
        String destination = "content://test.documents/export.json";
        PendingExport export = new PendingExport(null, null);
        check(!export.selectDestination(destination), "Reject a result without an approved export");
        export.start(document);
        check(export.take(true) == null, "Wait for the file picker");
        // Simulate process recreation while the picker is in the foreground.
        export = new PendingExport(export.document(), export.destination());
        check(export.selectDestination(destination), "Retain the destination returned after recreation");
        check(export.take(false) == null, "Do not export before renewed authentication");
        check(document.equals(export.document()), "Do not lose the document while locked");
        // Rotation while waiting for PIN entry must preserve the pending destination too.
        export = new PendingExport(export.document(), export.destination());
        PendingExport.Job job = export.take(true);
        check(job != null && document.equals(job.document) && destination.equals(job.destination),
                "Resume the original export after unlocking");
        check(export.take(true) == null, "Write each approved export once");
        check(export.document() == null && export.destination() == null, "Release the completed snapshot");
        export.start(document);
        export.selectDestination(destination);
        export.clear();
        check(export.take(true) == null, "Cancellation must not write a file");
        export.start(document);
        export.selectDestination(destination);
        export.start("new snapshot");
        check(export.take(true) == null, "A new export must not reuse the previous destination");
        PendingExport orphan = new PendingExport(null, destination);
        check(orphan.destination() == null && orphan.take(true) == null, "Discard orphan destinations");
        System.out.println("Export restoration, authentication and cancellation tests passed.");
    }
}
