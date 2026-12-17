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

import java.net.InetAddress;
import java.net.UnknownHostException;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class WriteBackpressureMonitorTest {

    @Test
    public void blockedWritesAreDeduplicatedByClient() throws UnknownHostException {
        InetAddress clientA = InetAddress.getByAddress(new byte[]{10, 0, 0, 1});
        InetAddress clientB = InetAddress.getByAddress(new byte[]{10, 0, 0, 2});
        WriteBackpressureMonitor monitor = new WriteBackpressureMonitor(50);

        // One slow browser opening several connections still counts as one blocked client.
        monitor.recordWrite(clientA, 100_000_000L);
        monitor.recordWrite(clientA, 100_000_000L);
        monitor.recordWrite(clientB, 100_000_000L);
        monitor.recordWrite(clientB, 1_000_000L);

        WriteBackpressureMonitor.Snapshot snapshot = monitor.snapshotAndReset();
        assertEquals(2, snapshot.blockedClients());
        assertEquals(3, snapshot.blockedWrites());
        assertEquals(4, snapshot.totalWrites());
        assertEquals(301_000_000L, snapshot.totalNanos());
        assertEquals(300_000_000L, snapshot.blockedNanos());
    }

    @Test
    public void snapshotResetsAccumulators() {
        WriteBackpressureMonitor monitor = new WriteBackpressureMonitor(50);
        monitor.recordWrite(null, 10_000_000L);
        WriteBackpressureMonitor.Snapshot first = monitor.snapshotAndReset();
        assertEquals(0, first.blockedClients());
        assertEquals(0, first.blockedWrites());
        assertEquals(1, first.totalWrites());

        WriteBackpressureMonitor.Snapshot second = monitor.snapshotAndReset();
        assertEquals(0, second.totalWrites());
        assertEquals(0, second.totalNanos());
        assertEquals(0, second.blockedClients());
    }

}
