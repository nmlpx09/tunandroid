// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

/** A single, explicitly requested search. A successful attempt stays connected. */
public final class ConnectionSearch {
    public static final int MAX_ATTEMPTS = 100;
    public enum Result { CONNECTED, EXHAUSTED, CANCELLED }
    public interface Attempt { boolean connectAndCheck(int number) throws InterruptedException; }
    public interface Cancellation { boolean isCancelled(); }
    private ConnectionSearch() { }

    public static Result run(Attempt attempt, Cancellation cancellation) throws InterruptedException {
        for (int number = 1; number <= MAX_ATTEMPTS; number++) {
            if (cancellation.isCancelled()) return Result.CANCELLED;
            if (attempt.connectAndCheck(number))
                return cancellation.isCancelled() ? Result.CANCELLED : Result.CONNECTED;
        }
        return cancellation.isCancelled() ? Result.CANCELLED : Result.EXHAUSTED;
    }
}
