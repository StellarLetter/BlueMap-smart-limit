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
package de.bluecolored.bluemap.fabric.network;

import de.bluecolored.bluemap.common.web.bandwidth.GameTrafficCounter;
import de.bluecolored.bluemap.core.logger.Logger;

import java.lang.reflect.Method;

/**
 * Reads ZstdNet's public-facing downstream byte counter (post-compression bytes written to
 * clients, including raw passthrough connections) and offers it to the bandwidth controller.
 * <p>
 * ZstdNet compresses the Minecraft TCP protocol before it leaves the server. Counting raw
 * Netty frames on the loopback backend would overstate the game's actual public bandwidth by
 * the compression ratio. This bridge is optional and reflection-based so BlueMap does not
 * depend on ZstdNet at build or runtime; without ZstdNet the raw Netty counter is used.
 */
public final class ZstdnetTrafficBridge {

    private static final String BOOTSTRAP_CLASS = "cn.tohsaka.factory.zstdnet.server.ServerProxyBootstrap";
    private static final Object LOCK = new Object();

    private static volatile Method currentHudSnapshotMethod;
    private static volatile Method zstdDownBytesMethod;
    private static volatile boolean installed;
    private static volatile boolean unavailable;

    private ZstdnetTrafficBridge() {
    }

    /**
     * Tries to install the ZstdNet public-traffic source. Returns false while ZstdNet is not
     * ready yet (the caller may retry) or when it is not available at all.
     */
    public static boolean tryInstall() {
        if (installed) return true;
        if (unavailable) return false;

        synchronized (LOCK) {
            if (installed) return true;
            if (unavailable) return false;

            try {
                Class<?> bootstrap = Class.forName(BOOTSTRAP_CLASS);
                Method snapshotMethod = bootstrap.getMethod("currentHudSnapshot");
                Object snapshot = snapshotMethod.invoke(null);
                if (snapshot == null) {
                    // ZstdNet is present but its runtime is not started yet; retry later.
                    return false;
                }

                Method downBytesMethod = snapshot.getClass().getMethod("zstdDownBytes");
                downBytesMethod.invoke(snapshot); // verify the access before installing

                currentHudSnapshotMethod = snapshotMethod;
                zstdDownBytesMethod = downBytesMethod;
                GameTrafficCounter.setMinecraftPublicOutboundSupplier(ZstdnetTrafficBridge::readPublicMinecraftBytes);
                installed = true;
                Logger.global.logInfo("Game traffic measurement: using ZstdNet public outbound bytes " +
                        "(post-compression) for Minecraft traffic; raw Netty counting remains the fallback.");
                return true;
            } catch (ClassNotFoundException e) {
                unavailable = true;
                Logger.global.logDebug("ZstdNet is not installed; using raw Minecraft Netty bytes for game traffic.");
                return false;
            } catch (ReflectiveOperationException | LinkageError e) {
                unavailable = true;
                Logger.global.logWarning("ZstdNet public traffic stats are unavailable; " +
                        "falling back to raw Minecraft Netty bytes for game traffic: " + e);
                return false;
            }
        }
    }

    public static boolean isInstalled() {
        return installed;
    }

    public static boolean isUnavailable() {
        return unavailable;
    }

    private static long readPublicMinecraftBytes() {
        try {
            Object snapshot = currentHudSnapshotMethod.invoke(null);
            if (snapshot == null) {
                throw new IllegalStateException("ZstdNet runtime is not ready");
            }
            return (Long) zstdDownBytesMethod.invoke(snapshot);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Never silently feed a stale/zero value: disable this source and fall back to raw counters.
            Logger.global.logWarning("Failed to read ZstdNet public traffic stats; " +
                    "disabling the ZstdNet traffic source and falling back to raw Minecraft bytes: " + e);
            GameTrafficCounter.setMinecraftPublicOutboundSupplier(null);
            return GameTrafficCounter.getRawOutboundBytes();
        }
    }

}
