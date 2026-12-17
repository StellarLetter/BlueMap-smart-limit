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

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class LimitingOutputStreamTest {

    @Test
    public void writeIsSplitIntoTokensAndDeliveredCompletely() throws Exception {
        byte[] data = new byte[10_000];
        new Random(1234).nextBytes(data);

        BandwidthLimiter limiter = new BandwidthLimiter(5_000_000, 1024);
        WriteBackpressureMonitor monitor = new WriteBackpressureMonitor(50);
        ByteArrayOutputStream target = new ByteArrayOutputStream();
        LimitingOutputStream out = new LimitingOutputStream(target, limiter, monitor,
                InetAddress.getByAddress(new byte[]{10, 0, 0, 1}));

        try {
            out.write(data, 0, data.length);
            out.flush();
        } finally {
            out.close();
            limiter.close();
        }

        assertArrayEquals(data, target.toByteArray());
        assertEquals(data.length, limiter.getWrittenBytes());
    }

}
