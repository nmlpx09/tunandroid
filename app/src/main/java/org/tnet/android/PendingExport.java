// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

/** An approved export waiting for a destination or renewed app authentication. */
public final class PendingExport {
    private String document, destination;

    public PendingExport(String document, String destination) {
        this.document = document;
        this.destination = document == null ? null : destination;
    }

    public String document() { return document; }
    public String destination() { return destination; }

    public void start(String document) {
        if (document == null) throw new IllegalArgumentException("Missing export document");
        this.document = document;
        destination = null;
    }

    public boolean selectDestination(String destination) {
        if (document == null || destination == null) return false;
        this.destination = destination;
        return true;
    }

    public void clear() { document = null; destination = null; }

    public Job take(boolean unlocked) {
        if (!unlocked || document == null || destination == null) return null;
        Job job = new Job(document, destination);
        clear();
        return job;
    }

    public static final class Job {
        public final String document, destination;
        private Job(String document, String destination) {
            this.document = document;
            this.destination = destination;
        }
    }
}
