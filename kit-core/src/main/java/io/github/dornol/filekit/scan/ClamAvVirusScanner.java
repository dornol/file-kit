package io.github.dornol.filekit.scan;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Streaming {@link VirusScanner} implementation for the ClamAV daemon's
 * {@code INSTREAM} protocol.
 *
 * <p>The input is sent in bounded chunks and is never buffered in memory by
 * this implementation. A scanner error or malformed daemon response returns
 * {@link ScanResult.Status#ERROR}; upload services using this result therefore
 * reject the file by default.</p>
 *
 * <p>The read timeout also bounds each blocked write while streaming (since
 * 0.2.4): a daemon that stops reading would otherwise block the uploading
 * thread forever, because {@link Socket} has no write timeout. A shared daemon
 * watchdog thread closes the socket when a single write is blocked longer
 * than the timeout. Time spent reading the caller's input does not count.</p>
 *
 * <p>ClamAV's TCP endpoint must be protected by network policy. Do not expose
 * it directly to untrusted networks.</p>
 */
public final class ClamAvVirusScanner implements VirusScanner {

    private static final byte[] INSTREAM_COMMAND = "zINSTREAM\0".getBytes(StandardCharsets.US_ASCII);
    private static final int BUFFER_SIZE = 32 * 1024;
    private static final int MAX_RESPONSE_BYTES = 4096;

    private static final ScheduledExecutorService WATCHDOG = createWatchdog();

    private final String host;
    private final int port;
    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;

    /**
     * Creates a scanner using the standard ClamAV port and five-second timeouts.
     *
     * @param host ClamAV daemon host
     */
    public ClamAvVirusScanner(String host) {
        this(host, 3310, Duration.ofSeconds(5), Duration.ofSeconds(30));
    }

    /**
     * Creates a scanner with explicit network settings.
     *
     * @param host            ClamAV daemon host
     * @param port            ClamAV daemon TCP port
     * @param connectTimeout  maximum time to establish a connection
     * @param readTimeout     maximum wait for the daemon: each socket read, and
     *                        (since 0.2.4) each blocked socket write while streaming
     */
    public ClamAvVirusScanner(String host, int port,
                              Duration connectTimeout, Duration readTimeout) {
        this.host = Objects.requireNonNull(host, "host");
        if (host.isBlank()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be between 1 and 65535: " + port);
        }
        this.connectTimeoutMillis = timeoutMillis(connectTimeout, "connectTimeout");
        this.readTimeoutMillis = timeoutMillis(readTimeout, "readTimeout");
        this.port = port;
    }

    @Override
    public ScanResult scan(byte[] fileBytes) {
        Objects.requireNonNull(fileBytes, "fileBytes");
        return scan(new ByteArrayInputStream(fileBytes));
    }

    @Override
    public ScanResult scan(InputStream inputStream) {
        Objects.requireNonNull(inputStream, "inputStream");
        WriteGuard guard = null;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMillis);
            socket.setSoTimeout(readTimeoutMillis);
            guard = new WriteGuard(socket, readTimeoutMillis);

            // dornguard-ignore java.resource-not-closed -- output only wraps socket.getOutputStream(); the Socket owns that stream and is closed by the enclosing try-with-resources
            DataOutputStream output = new DataOutputStream(
                    new BufferedOutputStream(socket.getOutputStream(), BUFFER_SIZE + Integer.BYTES));
            guard.begin();
            output.write(INSTREAM_COMMAND);
            guard.end();

            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                if (read == 0) {
                    continue;
                }
                guard.begin();
                output.writeInt(read);
                output.write(buffer, 0, read);
                guard.end();
            }
            guard.begin();
            output.writeInt(0);
            output.flush();
            guard.end();
            guard.close(); // reads are bounded by SO_TIMEOUT

            return parseResponse(readResponse(socket.getInputStream()));
        } catch (IOException e) {
            if (guard != null && guard.expired()) {
                return ScanResult.error("ClamAV scan failed: write timed out after " + readTimeoutMillis + "ms");
            }
            return ScanResult.error("ClamAV scan failed: " + e.getClass().getSimpleName());
        } finally {
            if (guard != null) {
                guard.close();
            }
        }
    }

    private static ScheduledExecutorService createWatchdog() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, r -> {
            Thread thread = new Thread(r, "file-kit-clamav-write-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /**
     * Closes the socket if a single write stays blocked longer than the timeout.
     * Only time between {@link #begin()} and {@link #end()} counts.
     */
    private static final class WriteGuard {
        private final Socket socket;
        private final long timeoutNanos;
        private final ScheduledFuture<?> task;
        private volatile long writeStartedNanos;
        private volatile boolean writing;
        private volatile boolean expired;

        WriteGuard(Socket socket, int timeoutMillis) {
            this.socket = socket;
            this.timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
            long periodMillis = Math.max(10, Math.min(1000, timeoutMillis / 4));
            this.task = WATCHDOG.scheduleWithFixedDelay(this::check, periodMillis, periodMillis,
                    TimeUnit.MILLISECONDS);
        }

        void begin() {
            writeStartedNanos = System.nanoTime();
            writing = true;
        }

        void end() {
            writing = false;
        }

        boolean expired() {
            return expired;
        }

        void close() {
            task.cancel(false);
        }

        private void check() {
            if (writing && System.nanoTime() - writeStartedNanos > timeoutNanos) {
                expired = true;
                task.cancel(false);
                try {
                    socket.close(); // unblocks the writer with a SocketException
                } catch (IOException ignored) {
                    // already closed or broken
                }
            }
        }
    }

    private static int timeoutMillis(Duration duration, String name) {
        Objects.requireNonNull(duration, name);
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        try {
            long millis = duration.toMillis();
            if (millis < 1 || millis > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(name + " is outside the supported range");
            }
            return (int) millis;
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(name + " is outside the supported range", e);
        }
    }

    private static String readResponse(InputStream input) throws IOException {
        byte[] response = new byte[MAX_RESPONSE_BYTES];
        int length = 0;
        int value;
        while (length < response.length && (value = input.read()) != -1) {
            if (value == 0 || value == '\n') {
                break;
            }
            response[length++] = (byte) value;
        }
        if (length == 0) {
            throw new IOException("ClamAV returned an empty response");
        }
        if (length == response.length) {
            throw new IOException("ClamAV response is too long");
        }
        return new String(response, 0, length, StandardCharsets.US_ASCII);
    }

    private static ScanResult parseResponse(String response) {
        if (response.endsWith("OK")) {
            return ScanResult.clean();
        }
        if (response.endsWith("FOUND")) {
            return ScanResult.infected(response);
        }
        return ScanResult.error("Unexpected ClamAV response");
    }
}
