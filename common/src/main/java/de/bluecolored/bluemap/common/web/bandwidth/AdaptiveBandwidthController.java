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
import de.bluecolored.bluemap.core.logger.Logger;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Samples the game outbound traffic and the socket backpressure and continuously updates the
 * shared {@link BandwidthLimiter}.
 * <p>
 * The primary allowance is {@code max(0, totalUpload - gameTrafficPeak - safetyMargin)}.
 * As a backstop for under-counted traffic, sustained blocked socket writes across several
 * distinct clients multiply the allowance by a backoff factor; it recovers gradually once
 * the block pressure disappears.
 */
public class AdaptiveBandwidthController implements AutoCloseable {

    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final long STATS_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final WriteBackpressureMonitor.Snapshot EMPTY_SNAPSHOT =
            new WriteBackpressureMonitor.Snapshot(0, 0, 0, 0, 0);

    private final BandwidthLimiter limiter;
    private final WriteBackpressureMonitor backpressure;
    private final LongSupplier gameOutboundBytes;
    private final BooleanSupplier gameSignalAvailable;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean started = new AtomicBoolean(false);

    private final double hardCapBytesPerSecond;
    private final double safetyMarginFraction;
    private final long sampleIntervalNanos;
    private final long holdNanos;
    private final double increaseMs;
    private final boolean backpressureEnabled;
    private final int backpressureMinClients;
    private final double backpressureBackoffFactor;
    private final double backpressureRecoveryMs;
    private final boolean zeroFallback;
    private final boolean logStats;

    private final ArrayDeque<Sample> samples = new ArrayDeque<>();
    private long lastSampleNanos = Long.MIN_VALUE;
    private long lastGameBytes;
    private double currentRate;
    private double congestionFactor = 1.0;
    private long nextBackoffAtNanos;
    private long congestionHoldUntilNanos;
    private boolean signalAvailableLast = true;
    private long lastStatsLogNanos;
    private volatile boolean closed;

    public AdaptiveBandwidthController(BandwidthLimiter limiter,
                                       WriteBackpressureMonitor backpressure,
                                       BandwidthLimitConfig config,
                                       LongSupplier gameOutboundBytes,
                                       BooleanSupplier gameSignalAvailable) {
        this.limiter = Objects.requireNonNull(limiter);
        this.backpressure = backpressure;
        this.gameOutboundBytes = Objects.requireNonNull(gameOutboundBytes);
        this.gameSignalAvailable = Objects.requireNonNull(gameSignalAvailable);
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "BlueMap-BandwidthControl");
            thread.setDaemon(true);
            return thread;
        });

        this.hardCapBytesPerSecond = config.getTotalUploadMbps() * 1_000_000.0 / 8.0;
        this.safetyMarginFraction = clamp(config.getSafetyMarginPercent() / 100.0, 0.0, 1.0);
        this.sampleIntervalNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(1, config.getSampleIntervalMs()));
        this.holdNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0, config.getHoldMs()));
        this.increaseMs = Math.max(0, config.getIncreaseMs());
        this.backpressureEnabled = config.isBackpressureEnabled();
        this.backpressureMinClients = Math.max(1, config.getBackpressureMinClients());
        this.backpressureBackoffFactor = clamp(config.getBackpressureBackoffFactor(), 0.0, 1.0);
        this.backpressureRecoveryMs = Math.max(0, config.getBackpressureRecoveryMs());
        this.zeroFallback = config.isZeroFallback();
        this.logStats = config.isLogStats();

        this.lastGameBytes = this.gameOutboundBytes.getAsLong();
    }

    public void start() {
        if (!started.compareAndSet(false, true)) return;

        long intervalMs = Math.max(1, TimeUnit.NANOSECONDS.toMillis(sampleIntervalNanos));
        executor.scheduleWithFixedDelay(this::runSampleSafely, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    private void runSampleSafely() {
        if (closed) return;
        try {
            sampleAt(System.nanoTime());
        } catch (Throwable t) {
            if (!closed) Logger.global.logError("Bandwidth controller failed to update the limiter", t);
        }
    }

    /**
     * Runs one control step. Visible for tests; production calls this from the scheduler thread.
     */
    synchronized void sampleAt(long nowNanos) {
        if (closed) return;

        if (lastSampleNanos == Long.MIN_VALUE) {
            lastSampleNanos = nowNanos;
            lastGameBytes = gameOutboundBytes.getAsLong();
            return;
        }

        long dtNanos = nowNanos - lastSampleNanos;
        if (dtNanos <= 0) return;
        lastSampleNanos = nowNanos;
        double dtMs = dtNanos / 1_000_000.0;

        long gameBytesNow = gameOutboundBytes.getAsLong();
        long gameBytesDelta = gameBytesNow >= lastGameBytes ? gameBytesNow - lastGameBytes : 0;
        lastGameBytes = gameBytesNow;
        double gameRate = gameBytesDelta * (double) NANOS_PER_SECOND / (double) dtNanos;

        WriteBackpressureMonitor.Snapshot bp =
                backpressure != null ? backpressure.snapshotAndReset() : EMPTY_SNAPSHOT;

        if (!gameSignalAvailable.getAsBoolean()) {
            samples.clear();
            if (signalAvailableLast) {
                signalAvailableLast = false;
                Logger.global.logWarning("Bandwidth controller: game traffic signal is unavailable, " +
                        "using fallback " + (zeroFallback ? "\"zero\"" : "\"static\""));
            }

            double fallbackRate = zeroFallback ? 0 : hardCapBytesPerSecond;
            currentRate = fallbackRate;
            limiter.setRate(fallbackRate);
            logStatsIfNeeded(nowNanos, 0, 0, fallbackRate, fallbackRate, bp, false);
            return;
        }

        if (!signalAvailableLast) {
            signalAvailableLast = true;
            Logger.global.logInfo("Bandwidth controller: game traffic signal is available.");
        }

        samples.addLast(new Sample(nowNanos, gameRate));
        while (!samples.isEmpty() && nowNanos - samples.peekFirst().nanos() > holdNanos) {
            samples.removeFirst();
        }

        double gamePeak = 0;
        for (Sample sample : samples) {
            if (sample.rate() > gamePeak) gamePeak = sample.rate();
        }

        double allowance = Math.max(0.0,
                hardCapBytesPerSecond - gamePeak - hardCapBytesPerSecond * safetyMarginFraction);

        boolean congested = backpressureEnabled
                && bp.blockedNanos() > 0
                && bp.blockedClients() >= backpressureMinClients;

        if (congested) {
            congestionHoldUntilNanos = nowNanos + holdNanos;
            if (nowNanos >= nextBackoffAtNanos) {
                congestionFactor *= 1.0 - backpressureBackoffFactor;
                if (congestionFactor < 0.001) congestionFactor = 0;
                long backoffInterval = Math.max(holdNanos, sampleIntervalNanos);
                nextBackoffAtNanos = nowNanos + backoffInterval;
                Logger.global.logInfo(String.format(Locale.ROOT,
                        "Bandwidth controller: socket backpressure on %d clients " +
                                "(blocked %.0f ms of %.0f ms); backoff factor is now %.3f",
                        bp.blockedClients(), bp.blockedNanos() / 1_000_000.0,
                        bp.totalNanos() / 1_000_000.0, congestionFactor));
            }
        } else if (nowNanos >= congestionHoldUntilNanos && congestionFactor < 1.0) {
            double recoveryAlpha = backpressureRecoveryMs <= 0
                    ? 1.0
                    : 1.0 - Math.exp(-dtMs / backpressureRecoveryMs);
            congestionFactor += (1.0 - congestionFactor) * recoveryAlpha;
            if (congestionFactor > 0.999) congestionFactor = 1.0;
            nextBackoffAtNanos = 0;
        }

        double targetRate = allowance * congestionFactor;
        double newRate;
        if (targetRate <= currentRate) {
            // Cut the allowance immediately when game traffic rises.
            newRate = targetRate;
        } else if (increaseMs <= 0) {
            newRate = targetRate;
        } else {
            double alpha = 1.0 - Math.exp(-dtMs / increaseMs);
            newRate = currentRate + (targetRate - currentRate) * alpha;
            if (targetRate - newRate < 0.001) newRate = targetRate;
        }

        newRate = clamp(newRate, 0.0, hardCapBytesPerSecond);
        currentRate = newRate;
        limiter.setRate(newRate);
        logStatsIfNeeded(nowNanos, gameRate, gamePeak, allowance, newRate, bp, true);
    }

    private void logStatsIfNeeded(long nowNanos, double gameRate, double gamePeak,
                                  double allowance, double rate, WriteBackpressureMonitor.Snapshot bp,
                                  boolean signalAvailable) {
        if (!logStats) return;
        if (lastStatsLogNanos != 0 && nowNanos - lastStatsLogNanos < STATS_INTERVAL_NANOS) return;
        lastStatsLogNanos = nowNanos;

        Logger.global.logInfo(String.format(Locale.ROOT,
                "[Bandwidth] cap=%.3f Mbps signal=%s game=%.0f KiB/s peak=%.0f KiB/s " +
                        "allowance=%.0f KiB/s rate=%.0f KiB/s congestionFactor=%.3f " +
                        "blockedClients=%d blocked=%.0f ms of %.0f ms",
                hardCapBytesPerSecond * 8.0 / 1_000_000.0,
                signalAvailable ? "ok" : "missing",
                gameRate / 1024.0, gamePeak / 1024.0, allowance / 1024.0, rate / 1024.0,
                congestionFactor, bp.blockedClients(),
                bp.blockedNanos() / 1_000_000.0, bp.totalNanos() / 1_000_000.0));
    }

    private static double clamp(double value, double min, double max) {
        if (!Double.isFinite(value)) return min;
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public void close() {
        closed = true;
        executor.shutdownNow();
    }

    private record Sample(long nanos, double rate) {}

}
