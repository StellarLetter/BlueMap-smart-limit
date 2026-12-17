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

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * Process-wide outbound byte counter for game traffic (Minecraft protocol + voice chat).
 * Platform implementations feed this counter from their network hooks.
 */
public final class GameTrafficCounter {

    private static final LongAdder OUTBOUND_BYTES = new LongAdder();
    private static final AtomicBoolean AVAILABLE = new AtomicBoolean(false);

    private GameTrafficCounter() {
    }

    /**
     * Marks the game traffic source as installed. Once a server-side connection has been
     * instrumented, a zero delta means "no game traffic", not "signal missing".
     */
    public static void markAvailable() {
        AVAILABLE.set(true);
    }

    public static void addOutbound(long bytes) {
        if (bytes > 0) {
            OUTBOUND_BYTES.add(bytes);
        }
    }

    public static long getOutboundBytes() {
        return OUTBOUND_BYTES.sum();
    }

    public static boolean isAvailable() {
        return AVAILABLE.get();
    }

}
