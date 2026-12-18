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

import org.jetbrains.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

/**
 * Process-wide outbound byte counter for game traffic (Minecraft protocol + voice chat).
 * Platform implementations feed this counter from their network hooks.
 * <p>
 * When a platform has a better source for the actual public Minecraft traffic (for example,
 * ZstdNet's post-compression wire counter), it can install it with
 * {@link #setMinecraftPublicOutboundSupplier(LongSupplier)}. The raw Netty counter is kept as
 * a fallback and for platforms without a compression proxy.
 */
public final class GameTrafficCounter {

    private static final LongAdder MINECRAFT_RAW_OUTBOUND_BYTES = new LongAdder();
    private static final LongAdder VOICE_OUTBOUND_BYTES = new LongAdder();
    private static final AtomicBoolean AVAILABLE = new AtomicBoolean(false);

    private static volatile LongSupplier minecraftPublicOutboundBytes;

    private GameTrafficCounter() {
    }

    /**
     * Marks the game traffic source as installed. Once a server-side connection has been
     * instrumented, a zero delta means "no game traffic", not "signal missing".
     */
    public static void markAvailable() {
        AVAILABLE.set(true);
    }

    public static void addMinecraftOutbound(long bytes) {
        if (bytes > 0) {
            MINECRAFT_RAW_OUTBOUND_BYTES.add(bytes);
        }
    }

    public static void addVoiceOutbound(long bytes) {
        if (bytes > 0) {
            VOICE_OUTBOUND_BYTES.add(bytes);
        }
    }

    /**
     * Returns the game outbound bytes used by the controller. If a platform-specific public
     * Minecraft byte supplier is installed, that value is used for Minecraft; otherwise the
     * raw Netty counter is used. Voice chat bytes are always included.
     */
    public static long getOutboundBytes() {
        LongSupplier publicSource = minecraftPublicOutboundBytes;
        long minecraftBytes = publicSource != null
                ? publicSource.getAsLong()
                : MINECRAFT_RAW_OUTBOUND_BYTES.sum();
        return minecraftBytes + VOICE_OUTBOUND_BYTES.sum();
    }

    /**
     * Returns the raw Minecraft Netty frame counter plus voice chat bytes.
     */
    public static long getRawOutboundBytes() {
        return MINECRAFT_RAW_OUTBOUND_BYTES.sum() + VOICE_OUTBOUND_BYTES.sum();
    }

    public static long getRawMinecraftOutboundBytes() {
        return MINECRAFT_RAW_OUTBOUND_BYTES.sum();
    }

    public static void setMinecraftPublicOutboundSupplier(@Nullable LongSupplier supplier) {
        minecraftPublicOutboundBytes = supplier;
    }

    public static boolean hasMinecraftPublicOutbound() {
        return minecraftPublicOutboundBytes != null;
    }

    public static String describeMinecraftOutboundSource() {
        return hasMinecraftPublicOutbound() ? "zstdnet-public" : "minecraft-raw";
    }

    public static boolean isAvailable() {
        return AVAILABLE.get();
    }

}
