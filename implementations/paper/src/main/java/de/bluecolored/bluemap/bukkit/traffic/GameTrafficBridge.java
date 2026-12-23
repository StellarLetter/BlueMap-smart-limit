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

import de.bluecolored.bluemap.core.logger.Logger;
import io.netty.channel.Channel;
import io.netty.channel.ChannelPipeline;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Installs the Paper-side game traffic sources that feed
 * {@link de.bluecolored.bluemap.common.web.bandwidth.GameTrafficCounter}.
 */
public final class GameTrafficBridge {

    private static final long RETRY_INTERVAL_MS = 1000L;
    private static final AtomicBoolean RAW_WARNED = new AtomicBoolean();

    private static volatile boolean started;
    private static volatile boolean stopped;
    private static volatile Thread thread;

    private GameTrafficBridge() {
    }

    public static void start() {
        if (started) return;
        started = true;
        stopped = false;

        for (Player player : Bukkit.getOnlinePlayers()) {
            installMinecraftCounter(player);
        }

        Thread retryThread = new Thread(GameTrafficBridge::retryBridges, "BlueMap-GameTraffic");
        retryThread.setDaemon(true);
        thread = retryThread;
        retryThread.start();
    }

    public static void stop() {
        stopped = true;
        started = false;
        Thread retryThread = thread;
        if (retryThread != null) retryThread.interrupt();
        thread = null;
    }

    private static void retryBridges() {
        while (!stopped) {
            try {
                ZstdnetTrafficBridge.tryInstall();
                VoicechatTrafficBridge.tryInstall();
            } catch (Throwable t) {
                Logger.global.logDebug("Game traffic bridge retry failed: " + t);
            }

            try {
                Thread.sleep(RETRY_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * Adds the raw Netty outbound counter to a player's connection. Called on join and for players
     * already online when the plugin is enabled.
     */
    public static void installMinecraftCounter(Player player) {
        try {
            Object nmsPlayer = player.getClass().getMethod("getHandle").invoke(player);
            Object listener = findFieldByType(nmsPlayer.getClass(),
                    "net.minecraft.server.network.ServerGamePacketListenerImpl").get(nmsPlayer);
            Object connection = findFieldByType(listener.getClass(),
                    "net.minecraft.network.Connection").get(listener);
            Object channelObject = findFieldByType(connection.getClass(),
                    "io.netty.channel.Channel").get(connection);
            if (!(channelObject instanceof Channel channel)) return;

            ChannelPipeline pipeline = channel.pipeline();
            if (pipeline.get(MinecraftOutboundHandler.NAME) == null) {
                pipeline.addFirst(MinecraftOutboundHandler.NAME, new MinecraftOutboundHandler());
            }
        } catch (Throwable t) {
            if (RAW_WARNED.compareAndSet(false, true)) {
                Logger.global.logWarning("Failed to install the raw Minecraft outbound traffic counter; " +
                        "Minecraft traffic is only measured when ZstdNet public stats are available: " + t);
            }
        }
    }

    private static Field findFieldByType(Class<?> type, String fieldTypeName) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                if (field.getType().getName().equals(fieldTypeName)) {
                    field.setAccessible(true);
                    return field;
                }
            }
        }
        throw new NoSuchFieldException(fieldTypeName + " in " + type.getName());
    }

}
