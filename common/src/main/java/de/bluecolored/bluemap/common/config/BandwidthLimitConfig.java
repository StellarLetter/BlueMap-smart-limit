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
package de.bluecolored.bluemap.common.config;

import lombok.Getter;
import lombok.Setter;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/**
 * Configuration for BlueMap's optional upload bandwidth limiting.
 */
@SuppressWarnings({"FieldMayBeFinal", "FieldCanBeLocal"})
@ConfigSerializable
@Getter
@Setter
public class BandwidthLimitConfig {

    private boolean enabled = false;

    /**
     * Hard cap for the server's total outbound traffic, in decimal megabits per second.
     * The game traffic is not shaped by BlueMap, so if it exceeds this cap on its own,
     * BlueMap's allowance becomes zero but the total can still exceed the cap.
     */
    private double totalUploadMbps = 0.0;

    /**
     * "adaptive" subtracts measured game traffic from the cap, "static" always uses the full cap.
     */
    private String mode = "adaptive";

    /**
     * What to do while the game traffic signal is unavailable: "static" keeps the hard cap,
     * "zero" pauses BlueMap uploads.
     */
    private String fallback = "static";

    /**
     * "auto" uses ZstdNet's post-compression public byte counter for Minecraft when ZstdNet is
     * installed, otherwise raw Netty frames. "raw" always counts raw Netty frames.
     */
    private String gameTrafficSource = "auto";

    private double safetyMarginPercent = 10.0;
    private int sampleIntervalMs = 100;
    private int holdMs = 1000;
    private int increaseMs = 1500;
    private int burstMs = 100;
    private int sendBufferKib = 32;

    /**
     * Backstop: if several distinct clients see their socket writes blocked for longer than
     * the threshold, assume the real uplink is saturated and back off further.
     */
    private boolean backpressureEnabled = true;
    private int backpressureThresholdMs = 50;
    private int backpressureMinClients = 2;
    private double backpressureBackoffFactor = 0.5;
    private int backpressureRecoveryMs = 5000;

    private boolean logStats = false;

    public boolean isAdaptive() {
        return "adaptive".equalsIgnoreCase(mode);
    }

    public boolean isStatic() {
        return "static".equalsIgnoreCase(mode);
    }

    public boolean isZeroFallback() {
        return "zero".equalsIgnoreCase(fallback);
    }

    public boolean isRawTrafficSource() {
        return "raw".equalsIgnoreCase(gameTrafficSource);
    }

    public boolean isAutoTrafficSource() {
        return "auto".equalsIgnoreCase(gameTrafficSource);
    }

}
