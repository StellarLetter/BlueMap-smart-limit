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
package de.bluecolored.bluemap.bukkit.traffic;

import de.bluecolored.bluemap.common.web.bandwidth.GameTrafficCounter;
import de.bluecolored.bluemap.core.logger.Logger;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Reads ZstdNet's public-facing downstream byte counter (post-compression bytes written to
 * clients, including raw passthrough connections) and offers it as the Minecraft traffic source.
 * <p>
 * This bridge is reflection-based so BlueMap does not depend on ZstdNet at build or runtime.
 * Without ZstdNet the raw Netty frame counter is used.
 */
final class ZstdnetTrafficBridge {

    private static final String BOOTSTRAP_CLASS = "cn.tohsaka.factory.zstdnet.server.ServerProxyBootstrap";
    private static final Object LOCK = new Object();

    private static volatile boolean installed;
    private static volatile boolean unavailable;
    private static volatile boolean warned;
    private static volatile Object runtime;
    private static volatile Method snapshotMethod;
    private static volatile Method downBytesMethod;

    private ZstdnetTrafficBridge() {
    }

    /**
     * Tries to install the ZstdNet public-traffic source. Returns false while ZstdNet is not
     * ready yet (the caller may retry) or when it is not available at all.
     */
    static boolean tryInstall() {
        if (installed) return true;
        if (unavailable) return false;

        synchronized (LOCK) {
            if (installed) return true;
            if (unavailable) return false;

            Plugin plugin = findPlugin("ZstdNet");
            if (plugin == null || !plugin.isEnabled()) {
                unavailable = true;
                Logger.global.logDebug("ZstdNet is not installed; using raw Minecraft Netty frames for game traffic.");
                return false;
            }

            try {
                Class<?> bootstrap = Class.forName(BOOTSTRAP_CLASS, true, plugin.getClass().getClassLoader());
                Object runtimeRef = null;
                Method snapshot;
                try {
                    snapshot = bootstrap.getMethod("currentHudSnapshot");
                } catch (NoSuchMethodException e) {
                    Field runtimeField = bootstrap.getDeclaredField("RUNTIME");
                    runtimeField.setAccessible(true);
                    runtimeRef = runtimeField.get(null);
                    snapshot = runtimeRef.getClass().getDeclaredMethod("hudSnapshot");
                    snapshot.setAccessible(true);
                }

                Object hud = snapshot.invoke(runtimeRef);
                if (hud == null) {
                    // ZstdNet is present but its runtime is not started yet; retry later.
                    return false;
                }

                Method downBytes = hud.getClass().getMethod("zstdDownBytes");
                downBytes.setAccessible(true);
                downBytes.invoke(hud); // verify the access before installing

                runtime = runtimeRef;
                snapshotMethod = snapshot;
                downBytesMethod = downBytes;
                GameTrafficCounter.setMinecraftPublicOutboundSupplier(ZstdnetTrafficBridge::readPublicMinecraftBytes);
                GameTrafficCounter.markAvailable();
                installed = true;
                Logger.global.logInfo("Game traffic measurement: using ZstdNet public outbound bytes " +
                        "(post-compression) for Minecraft traffic.");
                return true;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                unavailable = true;
                Logger.global.logWarning("ZstdNet public traffic stats are unavailable; " +
                        "using raw Minecraft Netty frames for game traffic: " + e);
                return false;
            }
        }
    }

    private static long readPublicMinecraftBytes() {
        try {
            Object hud = snapshotMethod.invoke(runtime);
            if (hud == null) {
                return GameTrafficCounter.getRawMinecraftOutboundBytes();
            }
            return (Long) downBytesMethod.invoke(hud);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Never silently feed a stale/zero value: fall back to the raw Minecraft counter.
            GameTrafficCounter.setMinecraftPublicOutboundSupplier(null);
            if (!warned) {
                warned = true;
                Logger.global.logWarning("Failed to read ZstdNet public traffic stats; " +
                        "falling back to raw Minecraft Netty frames: " + e);
            }
            return GameTrafficCounter.getRawMinecraftOutboundBytes();
        }
    }

    private static Plugin findPlugin(String name) {
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            if (plugin.getName().equalsIgnoreCase(name)) return plugin;
        }
        return null;
    }

}
