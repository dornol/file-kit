package io.github.dornol.filekit.scan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClamAvVirusScannerTest {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void cleanResponse_streamsInputAndReturnsClean() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Future<byte[]> received = executor.submit(() -> receiveAndRespond(server, "stream: OK\0"));
            ClamAvVirusScanner scanner = scanner(server);
            byte[] content = "large-ish content".repeat(1000).getBytes(StandardCharsets.UTF_8);

            ScanResult result = scanner.scan(content);

            assertEquals(ScanResult.Status.CLEAN, result.status());
            assertArrayEquals(content, received.get());
        }
    }

    @Test
    void infectedResponse_returnsInfected() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Future<byte[]> received = executor.submit(
                    () -> receiveAndRespond(server, "stream: Eicar-Test-Signature FOUND\0"));

            ScanResult result = scanner(server).scan("file".getBytes(StandardCharsets.UTF_8));

            assertEquals(ScanResult.Status.INFECTED, result.status());
            assertTrue(result.message().contains("Eicar-Test-Signature"));
            received.get();
        }
    }

    @Test
    void unexpectedResponse_returnsError() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Future<byte[]> received = executor.submit(
                    () -> receiveAndRespond(server, "unexpected\0"));

            ScanResult result = scanner(server).scan(new byte[]{1, 2, 3});

            assertEquals(ScanResult.Status.ERROR, result.status());
            received.get();
        }
    }

    @Test
    void unavailableDaemon_returnsError() throws IOException {
        try (ServerSocket server = new ServerSocket(0)) {
            ScanResult result = scanner(server).scan(new byte[]{1});
            assertEquals(ScanResult.Status.ERROR, result.status());
        }
    }

    @Test
    void invalidConfiguration_throws() {
        assertThrows(IllegalArgumentException.class, () -> new ClamAvVirusScanner(" "));
        assertThrows(IllegalArgumentException.class, () -> new ClamAvVirusScanner("localhost", 0,
                Duration.ofSeconds(1), Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new ClamAvVirusScanner("localhost", 3310,
                Duration.ZERO, Duration.ofSeconds(1)));
    }

    // ── Write stalls (daemon stops reading) ──────────────────────────

    /** Endless input: enough to fill any socket buffer once the peer stops reading. */
    private static InputStream endless() {
        return new InputStream() {
            @Override public int read() { return 'x'; }
            @Override public int read(byte[] b, int off, int len) {
                Arrays.fill(b, off, off + len, (byte) 'x');
                return len;
            }
        };
    }

    /** Accepts, then never reads — like a wedged clamd. Holds the socket until released. */
    private Future<?> acceptAndStall(ServerSocket server, CountDownLatch release) {
        return executor.submit(() -> {
            try (Socket ignored = server.accept()) {
                release.await();
            }
            return null;
        });
    }

    private static ServerSocket smallBufferServer() throws IOException {
        ServerSocket server = new ServerSocket();
        server.setReceiveBufferSize(4096);
        server.bind(new InetSocketAddress("localhost", 0));
        return server;
    }

    @Test
    void daemonStopsReading_writeTimesOut_returnsError() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (ServerSocket server = smallBufferServer()) {
            acceptAndStall(server, release);
            ClamAvVirusScanner scanner = new ClamAvVirusScanner("localhost", server.getLocalPort(),
                    Duration.ofSeconds(1), Duration.ofMillis(300));

            long start = System.nanoTime();
            ScanResult result = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> scanner.scan(endless()));
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

            assertEquals(ScanResult.Status.ERROR, result.status());
            assertTrue(result.message().contains("timed out"), result.message());
            assertTrue(elapsedMillis >= 250, "gave up too early: " + elapsedMillis + "ms");
        } finally {
            release.countDown();
        }
    }

    @Test
    void slowInputSource_isNotAWriteStall() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Future<byte[]> received = executor.submit(() -> receiveAndRespond(server, "stream: OK\0"));
            ClamAvVirusScanner scanner = new ClamAvVirusScanner("localhost", server.getLocalPort(),
                    Duration.ofSeconds(1), Duration.ofMillis(200));
            // Each chunk arrives after longer than the timeout; the socket itself never blocks.
            InputStream slow = new InputStream() {
                private int chunks = 3;
                @Override public int read() { throw new UnsupportedOperationException(); }
                @Override public int read(byte[] b, int off, int len) {
                    if (chunks-- == 0) {
                        return -1;
                    }
                    try {
                        Thread.sleep(400);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    b[off] = 'a';
                    return 1;
                }
            };

            ScanResult result = scanner.scan(slow);

            assertEquals(ScanResult.Status.CLEAN, result.status());
            assertArrayEquals("aaa".getBytes(StandardCharsets.US_ASCII), received.get());
        }
    }

    @Test
    void manyScans_afterTimeout_scannerStillUsable() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (ServerSocket stalled = smallBufferServer(); ServerSocket healthy = new ServerSocket(0)) {
            acceptAndStall(stalled, release);
            ClamAvVirusScanner stalledScanner = new ClamAvVirusScanner("localhost", stalled.getLocalPort(),
                    Duration.ofSeconds(1), Duration.ofMillis(200));
            ScanResult timedOut = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> stalledScanner.scan(endless()));
            assertEquals(ScanResult.Status.ERROR, timedOut.status());
            release.countDown();

            ExecutorService responder = Executors.newSingleThreadExecutor();
            try {
                Future<byte[]> received = responder.submit(() -> receiveAndRespond(healthy, "stream: OK\0"));
                ScanResult ok = scanner(healthy).scan(new byte[]{1, 2, 3});
                assertEquals(ScanResult.Status.CLEAN, ok.status());
                received.get();
            } finally {
                responder.shutdownNow();
            }
        } finally {
            release.countDown();
        }
    }

    @Test
    void largeHealthyScan_notInterruptedByWatchdog() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Future<byte[]> received = executor.submit(() -> receiveAndRespond(server, "stream: OK\0"));
            ClamAvVirusScanner scanner = new ClamAvVirusScanner("localhost", server.getLocalPort(),
                    Duration.ofSeconds(1), Duration.ofMillis(200));
            byte[] content = new byte[8 * 1024 * 1024];
            Arrays.fill(content, (byte) 7);

            ScanResult result = scanner.scan(content);

            assertEquals(ScanResult.Status.CLEAN, result.status());
            assertEquals(content.length, received.get().length);
        }
    }

    private static ClamAvVirusScanner scanner(ServerSocket server) {
        return new ClamAvVirusScanner("localhost", server.getLocalPort(),
                Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    private static byte[] receiveAndRespond(ServerSocket server, String response) throws Exception {
        try (Socket socket = server.accept(); DataInputStream input = new DataInputStream(socket.getInputStream())) {
            byte[] command = input.readNBytes("zINSTREAM\0".length());
            assertEquals("zINSTREAM\0", new String(command, StandardCharsets.US_ASCII));

            ByteArrayOutputStream received = new ByteArrayOutputStream();
            int length;
            while ((length = input.readInt()) != 0) {
                received.write(input.readNBytes(length));
            }
            socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            return received.toByteArray();
        }
    }
}
