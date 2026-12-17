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

import java.io.IOException;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A process-wide token bucket shared by all BlueMap HTTP connections.
 * Rates are expressed in bytes per second.
 */
public class BandwidthLimiter implements AutoCloseable {

    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final ReentrantLock lock = new ReentrantLock(true);
    private final Condition tokensAvailable = lock.newCondition();
    private final long capacity;
    private final LongAdder writtenBytes = new LongAdder();

    private double rateBytesPerSecond;
    private double tokens;
    private long lastRefillNanos;
    private boolean closed;

    public BandwidthLimiter(double rateBytesPerSecond, long capacityBytes) {
        if (capacityBytes <= 0) throw new IllegalArgumentException("capacityBytes must be positive");
        if (!Double.isFinite(rateBytesPerSecond) || rateBytesPerSecond < 0)
            throw new IllegalArgumentException("rateBytesPerSecond must be a finite, non-negative number");

        this.capacity = capacityBytes;
        this.rateBytesPerSecond = rateBytesPerSecond;
        this.tokens = rateBytesPerSecond > 0 ? capacityBytes : 0;
        this.lastRefillNanos = System.nanoTime();
    }

    public void setRate(double rateBytesPerSecond) {
        if (!Double.isFinite(rateBytesPerSecond) || rateBytesPerSecond < 0) rateBytesPerSecond = 0;

        lock.lock();
        try {
            refill(System.nanoTime());
            if (rateBytesPerSecond == 0 && this.rateBytesPerSecond > 0) {
                // Zero means "do not upload", not "allow one more burst".
                tokens = 0;
            }
            this.rateBytesPerSecond = rateBytesPerSecond;
            tokensAvailable.signalAll();
        } finally {
            lock.unlock();
        }
    }

    public double getRate() {
        lock.lock();
        try {
            return rateBytesPerSecond;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the number of bytes handed to the network layer since this limiter was created.
     */
    public long getWrittenBytes() {
        return writtenBytes.sum();
    }

    /**
     * Waits until at least one token is available and consumes between 1 and {@code wanted}
     * bytes. Callers write only the returned number of bytes and call again for the rest.
     */
    public int acquire(int wanted) throws InterruptedException, IOException {
        if (wanted <= 0) return 0;

        lock.lockInterruptibly();
        try {
            while (!closed) {
                long now = System.nanoTime();
                refill(now);

                int grant = (int) Math.min(wanted, (long) tokens);
                if (grant > 0) {
                    tokens -= grant;
                    return grant;
                }

                if (rateBytesPerSecond <= 0) {
                    tokensAvailable.await();
                } else {
                    double missing = Math.min(wanted, capacity) - tokens;
                    long waitNanos = (long) Math.ceil(missing / rateBytesPerSecond * NANOS_PER_SECOND);
                    if (waitNanos <= 0) waitNanos = 1;
                    tokensAvailable.awaitNanos(waitNanos);
                }
            }
            throw new IOException("Bandwidth limiter is closed");
        } finally {
            lock.unlock();
        }
    }

    public void recordWritten(long bytes) {
        if (bytes > 0) writtenBytes.add(bytes);
    }

    private void refill(long now) {
        long elapsed = now - lastRefillNanos;
        if (elapsed <= 0) return;

        lastRefillNanos = now;
        if (rateBytesPerSecond <= 0) return;

        double added = rateBytesPerSecond * elapsed / NANOS_PER_SECOND;
        tokens = Math.min(capacity, tokens + added);
    }

    @Override
    public void close() {
        lock.lock();
        try {
            closed = true;
            tokensAvailable.signalAll();
        } finally {
            lock.unlock();
        }
    }

}
