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
import de.bluecolored.bluemap.common.config.ConfigurationException;
import de.bluecolored.bluemap.core.logger.Logger;
import org.jetbrains.annotations.Nullable;

import java.io.Closeable;
import java.util.Locale;

/**
 * Owns the runtime objects of the upload bandwidth limiter and wires them to the platform's
 * game traffic counter.
 */
public final class BandwidthLimitRuntime implements Closeable {

    private final BandwidthLimiter limiter;
    private final WriteBackpressureMonitor backpressure;
    private final @Nullable AdaptiveBandwidthController controller;
    private final int socketSendBufferBytes;

    private BandwidthLimitRuntime(BandwidthLimiter limiter, WriteBackpressureMonitor backpressure,
                                  @Nullable AdaptiveBandwidthController controller, int socketSendBufferBytes) {
        this.limiter = limiter;
        this.backpressure = backpressure;
        this.controller = controller;
        this.socketSendBufferBytes = socketSendBufferBytes;
    }

    /**
     * Creates the limiter when the configuration enables it. Returns null when disabled.
     */
    public static @Nullable BandwidthLimitRuntime create(@Nullable BandwidthLimitConfig config)
            throws ConfigurationException {
        if (config == null || !config.isEnabled()) return null;

        validate(config);

        double capBytesPerSecond = config.getTotalUploadMbps() * 1_000_000.0 / 8.0;
        long burstBytes = Math.max(1L,
                Math.round(capBytesPerSecond * Math.max(1, config.getBurstMs()) / 1000.0));

        BandwidthLimiter limiter = new BandwidthLimiter(
                config.isStatic() ? capBytesPerSecond : 0.0,
                burstBytes
        );
        WriteBackpressureMonitor backpressure = new WriteBackpressureMonitor(
                config.getBackpressureThresholdMs());

        AdaptiveBandwidthController controller = null;
        if (config.isAdaptive()) {
            java.util.function.LongSupplier gameOutboundBytes = config.isRawTrafficSource()
                    ? GameTrafficCounter::getRawOutboundBytes
                    : GameTrafficCounter::getOutboundBytes;
            controller = new AdaptiveBandwidthController(
                    limiter,
                    backpressure,
                    config,
                    gameOutboundBytes,
                    GameTrafficCounter::isAvailable
            );
            controller.start();
        }

        int sendBufferBytes = config.getSendBufferKib() > 0 ? config.getSendBufferKib() * 1024 : -1;

        String gameTrafficSource = config.isRawTrafficSource()
                ? "minecraft-raw"
                : GameTrafficCounter.describeMinecraftOutboundSource();
        Logger.global.logInfo(String.format(Locale.ROOT,
                "Bandwidth limiter enabled: mode=%s, total-upload=%.3f Mbps, burst=%d ms, game-traffic=%s+voice",
                config.isStatic() ? "static" : "adaptive", config.getTotalUploadMbps(),
                config.getBurstMs(), gameTrafficSource));

        return new BandwidthLimitRuntime(limiter, backpressure, controller, sendBufferBytes);
    }

    private static void validate(BandwidthLimitConfig config) throws ConfigurationException {
        if (!Double.isFinite(config.getTotalUploadMbps()) || config.getTotalUploadMbps() <= 0) {
            throw new ConfigurationException(
                    "bandwidth-limit.total-upload-mbps must be greater than 0 when bandwidth limiting is enabled");
        }
        if (!config.isAdaptive() && !config.isStatic()) {
            throw new ConfigurationException(
                    "bandwidth-limit.mode must be either \"adaptive\" or \"static\"");
        }
        if (!config.isZeroFallback() && !"static".equalsIgnoreCase(config.getFallback())) {
            throw new ConfigurationException(
                    "bandwidth-limit.fallback must be either \"static\" or \"zero\"");
        }
        if (!config.isRawTrafficSource() && !config.isAutoTrafficSource()) {
            throw new ConfigurationException(
                    "bandwidth-limit.game-traffic-source must be either \"auto\" or \"raw\"");
        }
        if (config.getSafetyMarginPercent() < 0 || config.getSafetyMarginPercent() > 100) {
            throw new ConfigurationException(
                    "bandwidth-limit.safety-margin-percent must be between 0 and 100");
        }
        if (config.getSampleIntervalMs() < 10 || config.getSampleIntervalMs() > 60000) {
            throw new ConfigurationException(
                    "bandwidth-limit.sample-interval-ms must be between 10 and 60000");
        }
        if (config.getHoldMs() < 0 || config.getHoldMs() > 600000) {
            throw new ConfigurationException(
                    "bandwidth-limit.hold-ms must be between 0 and 600000");
        }
        if (config.getIncreaseMs() < 0) {
            throw new ConfigurationException("bandwidth-limit.increase-ms must not be negative");
        }
        if (config.getBurstMs() < 1) {
            throw new ConfigurationException("bandwidth-limit.burst-ms must be at least 1");
        }
        if (config.getSendBufferKib() < 0) {
            throw new ConfigurationException("bandwidth-limit.send-buffer-kib must not be negative");
        }
        if (config.isBackpressureEnabled()) {
            if (config.getBackpressureThresholdMs() < 1) {
                throw new ConfigurationException(
                        "bandwidth-limit.backpressure-threshold-ms must be at least 1");
            }
            if (config.getBackpressureMinClients() < 1) {
                throw new ConfigurationException(
                        "bandwidth-limit.backpressure-min-clients must be at least 1");
            }
            if (!Double.isFinite(config.getBackpressureBackoffFactor())
                    || config.getBackpressureBackoffFactor() <= 0
                    || config.getBackpressureBackoffFactor() > 1) {
                throw new ConfigurationException(
                        "bandwidth-limit.backpressure-backoff-factor must be between 0 (exclusive) and 1");
            }
            if (config.getBackpressureRecoveryMs() < 0) {
                throw new ConfigurationException(
                        "bandwidth-limit.backpressure-recovery-ms must not be negative");
            }
        }
    }

    public BandwidthLimiter getLimiter() {
        return limiter;
    }

    public WriteBackpressureMonitor getBackpressure() {
        return backpressure;
    }

    public @Nullable AdaptiveBandwidthController getController() {
        return controller;
    }

    /**
     * @return the configured send buffer size in bytes, or -1 to leave the default untouched.
     */
    public int getSocketSendBufferBytes() {
        return socketSendBufferBytes;
    }

    @Override
    public void close() {
        if (controller != null) controller.close();
        limiter.close();
    }

}
