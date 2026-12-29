import org.tnet.android.ConnectionSearch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class ConnectionSearchTest {
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        require(ConnectionSearch.run(n -> { require(n == calls.incrementAndGet(), "Attempt numbers"); return false; },
                () -> false) == ConnectionSearch.Result.EXHAUSTED, "Failure must exhaust");
        require(calls.get() == 100, "Exactly one hundred attempts, never 101");
        calls.set(0);
        require(ConnectionSearch.run(n -> { calls.incrementAndGet(); return n == 3; },
                () -> false) == ConnectionSearch.Result.CONNECTED, "Third attempt succeeds");
        require(calls.get() == 3, "Do not disconnect a successful connection");
        calls.set(0);
        require(ConnectionSearch.run(n -> { calls.incrementAndGet(); return true; },
                () -> true) == ConnectionSearch.Result.CANCELLED, "Initial cancellation");
        require(calls.get() == 0, "No new connection after cancellation");
        AtomicBoolean cancelled = new AtomicBoolean();
        calls.set(0);
        require(ConnectionSearch.run(n -> { calls.incrementAndGet(); cancelled.set(n == 2); return false; },
                cancelled::get) == ConnectionSearch.Result.CANCELLED, "Cancellation between attempts");
        require(calls.get() == 2, "No retry after cancellation");
        cancelled.set(false);
        require(ConnectionSearch.run(n -> { cancelled.set(true); return true; },
                cancelled::get) == ConnectionSearch.Result.CANCELLED, "Cancellation wins a success race");
        try {
            ConnectionSearch.run(n -> { throw new InterruptedException(); }, () -> false);
            throw new AssertionError("Interrupted search continued");
        } catch (InterruptedException expected) { }
        System.out.println("Connection search tests passed (limit, success, cancellation, interruption)");
    }
}
