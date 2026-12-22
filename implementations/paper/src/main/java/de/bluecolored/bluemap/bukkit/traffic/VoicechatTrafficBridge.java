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
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Counts Simple Voice Chat UDP payloads sent by the server. The plugin's socket is replaced with a
 * delegating proxy; no compile-time dependency on the voice chat plugin is needed.
 */
final class VoicechatTrafficBridge {

    private static final String VOICECHAT_CLASS = "de.maxhenkel.voicechat.Voicechat";
    private static final String SOCKET_INTERFACE = "de.maxhenkel.voicechat.api.VoicechatSocket";
    private static final String SERVER_EVENTS_FIELD = "SERVER";
    private static final String SOCKET_FIELD = "socket";

    private static volatile boolean unavailable;
    private static volatile Object wrappedServer;

    private VoicechatTrafficBridge() {
    }

    /**
     * Installs the voice-chat counter when the voice server is running. Returns false while the
     * plugin or its server is not available yet; the caller may retry.
     */
    static boolean tryInstall() {
        if (unavailable) return false;

        Plugin plugin = findPlugin("voicechat");
        if (plugin == null || !plugin.isEnabled()) return false;

        try {
            ClassLoader classLoader = plugin.getClass().getClassLoader();
            Class<?> voicechatClass = Class.forName(VOICECHAT_CLASS, true, classLoader);
            Object serverEvents = voicechatClass.getField(SERVER_EVENTS_FIELD).get(null);
            if (serverEvents == null) return false;

            Object server = serverEvents.getClass().getMethod("getServer").invoke(serverEvents);
            if (server == null) return false; // not started yet, or voice chat is disabled
            if (server == wrappedServer) return true;

            Field socketField = findField(server.getClass(), SOCKET_FIELD);
            if (socketField == null) {
                unavailable = true;
                Logger.global.logWarning("Simple Voice Chat server socket not found; " +
                        "voice traffic will not be counted.");
                return false;
            }
            socketField.setAccessible(true);

            Object original = socketField.get(server);
            if (original == null) return false;

            Class<?> socketInterface = Class.forName(SOCKET_INTERFACE, true, classLoader);
            Object wrapper = Proxy.newProxyInstance(classLoader, new Class<?>[]{socketInterface},
                    new CountingSocketHandler(original));
            socketField.set(server, wrapper);

            wrappedServer = server;
            Logger.global.logInfo("Game traffic measurement: counting Simple Voice Chat UDP outbound payloads.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            unavailable = true;
            Logger.global.logWarning("Failed to count Simple Voice Chat UDP traffic; " +
                    "voice traffic will not be included: " + e);
            return false;
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // continue with the superclass
            }
        }
        return null;
    }

    private static Plugin findPlugin(String name) {
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            if (plugin.getName().equalsIgnoreCase(name)) return plugin;
        }
        return null;
    }

    private static final class CountingSocketHandler implements InvocationHandler {

        private final Object delegate;

        private CountingSocketHandler(Object delegate) {
            this.delegate = delegate;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == (args != null ? args[0] : null);
                    case "toString" -> delegate.toString();
                    default -> null;
                };
            }

            if ("send".equals(method.getName()) && method.getParameterCount() == 2
                    && args != null && args[0] instanceof byte[] data) {
                GameTrafficCounter.addVoiceOutbound(data.length);
            }

            try {
                return method.invoke(delegate, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

    }

}
