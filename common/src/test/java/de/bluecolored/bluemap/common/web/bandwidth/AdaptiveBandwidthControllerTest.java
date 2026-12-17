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

import de.bluecolored.bluemap.common.config.BandwidthLimitConfig;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class AdaptiveBandwidthControllerTest {

    // 8 Mbps = 1,000,000 bytes/s. With the default 10% margin, the idle allowance is 900,000 B/s.
    private static final double HARD_CAP = 1_000_000.0;
    private static final double IDLE_ALLOWANCE = 900_000.0;

    @Test
    public void allowanceFollowsMeasuredGameTrafficWithPeakHold() throws Exception {
        BandwidthLimitConfig config = baseConfig();
        BandwidthLimiter limiter = new BandwidthLimiter(0, 100_000);
        WriteBackpressureMonitor backpressure = new WriteBackpressureMonitor(50);
        AtomicLong gameBytes = new AtomicLong();
        AtomicBoolean available = new AtomicBoolean(true);
        AdaptiveBandwidthController controller = new AdaptiveBandwidthController(
                limiter, backpressure, config, gameBytes::get, available::get);

        try {
            controller.sampleAt(0);
            controller.sampleAt(millis(100));
            assertEquals(IDLE_ALLOWANCE, limiter.getRate(), 1.0);

            // 100,000 bytes in a 100 ms interval equals 1 Mbps, which fills the cap on its own.
            gameBytes.addAndGet(100_000);
            controller.sampleAt(millis(200));
            assertEquals(0.0, limiter.getRate(), 1.0);

            // Peak is held for one second, so the allowance does not immediately recover.
            controller.sampleAt(millis(300));
            assertEquals(0.0, limiter.getRate(), 1.0);

            controller.sampleAt(millis(1300));
            assertEquals(IDLE_ALLOWANCE, limiter.getRate(), 1.0);
        } finally {
            controller.close();
            limiter.close();
        }
    }

    @Test
    public void oneBlockedClientDoesNotTriggerBackoff() throws Exception {
        BandwidthLimitConfig config = baseConfig();
        BandwidthLimiter limiter = new BandwidthLimiter(0, 100_000);
        WriteBackpressureMonitor backpressure = new WriteBackpressureMonitor(50);
        AtomicLong gameBytes = new AtomicLong();
        AtomicBoolean available = new AtomicBoolean(true);
        AdaptiveBandwidthController controller = new AdaptiveBandwidthController(
                limiter, backpressure, config, gameBytes::get, available::get);
        InetAddress clientA = InetAddress.getByAddress(new byte[]{10, 0, 0, 1});

        try {
            controller.sampleAt(0);
            controller.sampleAt(millis(100));
            assertEquals(IDLE_ALLOWANCE, limiter.getRate(), 1.0);

            backpressure.recordWrite(clientA, TimeUnit.MILLISECONDS.toNanos(80));
            controller.sampleAt(millis(200));
            assertEquals(IDLE_ALLOWANCE, limiter.getRate(), 1.0);
        } finally {
            controller.close();
            limiter.close();
        }
    }

    @Test
    public void backpressureOnMultipleClientsBacksOffAndRecoversSlowly() throws Exception {
        BandwidthLimitConfig config = baseConfig();
        BandwidthLimiter limiter = new BandwidthLimiter(0, 100_000);
        WriteBackpressureMonitor backpressure = new WriteBackpressureMonitor(50);
        AtomicLong gameBytes = new AtomicLong();
        AtomicBoolean available = new AtomicBoolean(true);
        AdaptiveBandwidthController controller = new AdaptiveBandwidthController(
                limiter, backpressure, config, gameBytes::get, available::get);
        InetAddress clientA = InetAddress.getByAddress(new byte[]{10, 0, 0, 1});
        InetAddress clientB = InetAddress.getByAddress(new byte[]{10, 0, 0, 2});

        try {
            controller.sampleAt(0);
            controller.sampleAt(millis(100));
            assertEquals(IDLE_ALLOWANCE, limiter.getRate(), 1.0);

            backpressure.recordWrite(clientA, TimeUnit.MILLISECONDS.toNanos(80));
            backpressure.recordWrite(clientB, TimeUnit.MILLISECONDS.toNanos(80));
            controller.sampleAt(millis(200));
            assertEquals(IDLE_ALLOWANCE * 0.5, limiter.getRate(), 1.0);

            // The factor is held for the hold window before it may recover.
            controller.sampleAt(millis(400));
            assertEquals(IDLE_ALLOWANCE * 0.5, limiter.getRate(), 1.0);

            controller.sampleAt(millis(1500));
            assertTrue(limiter.getRate() > IDLE_ALLOWANCE * 0.5);
            assertTrue(limiter.getRate() < IDLE_ALLOWANCE);
        } finally {
            controller.close();
            limiter.close();
        }
    }

    @Test
    public void unavailableSignalUsesConfiguredFallback() throws Exception {
        BandwidthLimitConfig config = baseConfig();
        BandwidthLimiter limiter = new BandwidthLimiter(0, 100_000);
        AtomicLong gameBytes = new AtomicLong();
        AtomicBoolean available = new AtomicBoolean(false);
        AdaptiveBandwidthController controller = new AdaptiveBandwidthController(
                limiter, null, config, gameBytes::get, available::get);

        try {
            controller.sampleAt(0);
            controller.sampleAt(millis(100));
            assertEquals(HARD_CAP, limiter.getRate(), 1.0);

            available.set(true);
            controller.sampleAt(millis(200));
            assertEquals(IDLE_ALLOWANCE, limiter.getRate(), 1.0);
        } finally {
            controller.close();
            limiter.close();
        }
    }

    private static BandwidthLimitConfig baseConfig() {
        BandwidthLimitConfig config = new BandwidthLimitConfig();
        config.setEnabled(true);
        config.setTotalUploadMbps(8.0);
        config.setMode("adaptive");
        config.setFallback("static");
        config.setSafetyMarginPercent(10.0);
        config.setSampleIntervalMs(100);
        config.setHoldMs(1000);
        config.setIncreaseMs(0);
        config.setBurstMs(100);
        config.setSendBufferKib(32);
        config.setBackpressureEnabled(true);
        config.setBackpressureThresholdMs(50);
        config.setBackpressureMinClients(2);
        config.setBackpressureBackoffFactor(0.5);
        config.setBackpressureRecoveryMs(5000);
        config.setLogStats(false);
        return config;
    }

    private static long millis(long milliseconds) {
        return TimeUnit.MILLISECONDS.toNanos(milliseconds);
    }

}
