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
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class MinecraftOutboundHandlerTest {

    @Test
    public void countsOutboundByteBuf() {
        long before = GameTrafficCounter.getRawMinecraftOutboundBytes();
        EmbeddedChannel channel = new EmbeddedChannel(new MinecraftOutboundHandler());
        try {
            channel.writeOutbound(Unpooled.wrappedBuffer(new byte[128]));

            assertEquals(before + 128, GameTrafficCounter.getRawMinecraftOutboundBytes());

            ByteBuf outbound = channel.readOutbound();
            assertEquals(128, outbound.readableBytes());
            outbound.release();
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    public void ignoresNonByteBufMessages() {
        long before = GameTrafficCounter.getRawMinecraftOutboundBytes();
        EmbeddedChannel channel = new EmbeddedChannel(new MinecraftOutboundHandler());
        try {
            channel.writeOutbound("not a buffer");

            assertEquals(before, GameTrafficCounter.getRawMinecraftOutboundBytes());
            assertEquals("not a buffer", channel.readOutbound());
        } finally {
            channel.finishAndReleaseAll();
        }
    }

}
