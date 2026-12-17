/*
 * This file is part of BlueMap, licensed under the MIT License (MIT).
 *
 * Copyright (c) Blue (Lukas Rieger) <https://bluecolored.de>
 * Copyright (c) contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package de.bluecolored.bluemap.common.web.bandwidth;

import java.net.InetAddress;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Observes how long blocking socket writes take. A write that takes at least
 * {@code thresholdNanos} is treated as backpressure from a full socket send buffer.
 * Samples are aggregated per interval, deduplicated by client address, so one slow
 * client opening several connections still counts as one client.
 */
public class WriteBackpressureMonitor {

    public record Snapshot(long blockedNanos, long totalNanos, int blockedWrites, int totalWrites,
                           int blockedClients) {

        public double blockedRatio() {
            return totalNanos <= 0 ? 0 : (double) blockedNanos / (double) totalNanos;
        }

    }

    private final long thresholdNanos;
    private final ReentrantLock lock = new ReentrantLock();
    private final Set<InetAddress> blockedClients = new HashSet<>();

    private long blockedNanos;
    private long totalNanos;
    private int blockedWrites;
    private int totalWrites;

    public WriteBackpressureMonitor(int thresholdMillis) {
        this.thresholdNanos = Math.max(1L, thresholdMillis) * 1_000_000L;
    }

    public void recordWrite(InetAddress clientAddress, long durationNanos) {
        lock.lock();
        try {
            totalNanos += Math.max(0L, durationNanos);
            totalWrites++;
            if (durationNanos >= thresholdNanos) {
                blockedNanos += durationNanos;
                blockedWrites++;
                blockedClients.add(clientAddress);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the counters accumulated since the previous call and resets them.
     */
    public Snapshot snapshotAndReset() {
        lock.lock();
        try {
            Snapshot snapshot = new Snapshot(blockedNanos, totalNanos, blockedWrites, totalWrites,
                    blockedClients.size());
            blockedNanos = 0;
            totalNanos = 0;
            blockedWrites = 0;
            totalWrites = 0;
            blockedClients.clear();
            return snapshot;
        } finally {
            lock.unlock();
        }
    }

}
