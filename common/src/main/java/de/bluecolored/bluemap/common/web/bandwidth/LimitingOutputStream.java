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

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.util.Objects;

/**
 * Throttles writes to a socket through a shared {@link BandwidthLimiter}. Each underlying write
 * is timed so that {@link WriteBackpressureMonitor} can detect a saturated socket send buffer.
 */
public class LimitingOutputStream extends FilterOutputStream {

    private final BandwidthLimiter limiter;
    private final WriteBackpressureMonitor backpressure;
    private final InetAddress clientAddress;

    public LimitingOutputStream(OutputStream out, BandwidthLimiter limiter,
                                WriteBackpressureMonitor backpressure, InetAddress clientAddress) {
        super(out);
        this.limiter = Objects.requireNonNull(limiter);
        this.backpressure = backpressure;
        this.clientAddress = clientAddress;
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[]{(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        Objects.checkFromIndexSize(off, len, b.length);

        int position = off;
        int remaining = len;
        while (remaining > 0) {
            int granted;
            try {
                granted = limiter.acquire(remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Interrupted while waiting for upload bandwidth");
            }

            long start = System.nanoTime();
            out.write(b, position, granted);
            long elapsed = System.nanoTime() - start;

            limiter.recordWritten(granted);
            if (backpressure != null) backpressure.recordWrite(clientAddress, elapsed);

            position += granted;
            remaining -= granted;
        }
    }

    @Override
    public void flush() throws IOException {
        out.flush();
    }

    @Override
    public void close() throws IOException {
        out.close();
    }

}
