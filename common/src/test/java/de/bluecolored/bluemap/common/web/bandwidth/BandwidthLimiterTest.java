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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class BandwidthLimiterTest {

    @Test
    public void limitsThroughputToConfiguredRate() throws IOException, InterruptedException {
        int rate = 100_000;
        int capacity = 10_000;
        BandwidthLimiter limiter = new BandwidthLimiter(rate, capacity);
        int wanted = 2048;

        long start = System.nanoTime();
        long acquired = 0;
        long elapsed;
        do {
            acquired += limiter.acquire(wanted);
            elapsed = System.nanoTime() - start;
        } while (elapsed < TimeUnit.MILLISECONDS.toNanos(200));

        double expected = rate * (elapsed / 1_000_000_000.0);
        assertTrue(acquired >= expected * 0.8, "acquired " + acquired + " vs expected " + expected);
        assertTrue(acquired <= expected + capacity * 2.0, "acquired " + acquired + " vs expected " + expected);
        limiter.close();
    }

    @Test
    public void largeAcquireIsServedInBoundedChunks() throws IOException, InterruptedException {
        BandwidthLimiter limiter = new BandwidthLimiter(1_000_000, 1024);
        int grant = limiter.acquire(8192);
        assertTrue(grant > 0);
        assertTrue(grant <= 1024);
        limiter.close();
    }

    @Test
    public void zeroRateStopsEvenWhenTokensAreAvailable() throws Exception {
        BandwidthLimiter limiter = new BandwidthLimiter(1_000_000, 4096);
        limiter.setRate(0);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> future = executor.submit(() -> limiter.acquire(1024));
            Thread.sleep(150);
            assertFalse(future.isDone(), "limiter must not grant bytes at rate 0");

            limiter.setRate(1_000_000);
            assertTrue(future.get(2, TimeUnit.SECONDS) > 0);
        } finally {
            executor.shutdownNow();
            limiter.close();
        }
    }

    @Test
    public void closeUnblocksWaitingWriters() throws Exception {
        BandwidthLimiter limiter = new BandwidthLimiter(0, 1024);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> future = executor.submit(() -> limiter.acquire(1024));
            Thread.sleep(100);
            assertFalse(future.isDone());

            limiter.close();
            ExecutionException exception = org.junit.jupiter.api.Assertions.assertThrows(
                    ExecutionException.class, () -> future.get(2, TimeUnit.SECONDS));
            assertInstanceOf(IOException.class, exception.getCause());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void writtenBytesAreCounted() {
        BandwidthLimiter limiter = new BandwidthLimiter(1000, 1000);
        limiter.recordWritten(123);
        limiter.recordWritten(0);
        limiter.recordWritten(-5);
        assertEquals(123, limiter.getWrittenBytes());
        limiter.close();
    }

}
