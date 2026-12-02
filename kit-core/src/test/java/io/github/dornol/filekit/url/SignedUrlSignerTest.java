package io.github.dornol.filekit.url;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignedUrlSignerTest {

    private static final byte[] SECRET =
            "test-secret-key-for-signing-1234".getBytes();
    private static final Instant FIXED_NOW =
            Instant.parse("2026-04-19T12:00:00Z");

    private SignedUrlSigner newSigner() {
        return new SignedUrlSigner(SECRET, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    private static long[] parseFragment(String fragment) {
        // "exp=NNN&sig=..."
        String[] parts = fragment.split("&", 2);
        long exp = Long.parseLong(parts[0].substring("exp=".length()));
        return new long[]{exp};
    }

    private static String sigFromFragment(String fragment) {
        int idx = fragment.indexOf("&sig=");
        return fragment.substring(idx + "&sig=".length());
    }

    // S1
    @Test
    void signAndVerify_roundtrip() {
        SignedUrlSigner signer = newSigner();
        String fragment = signer.sign("file-123", FIXED_NOW.plus(Duration.ofHours(1)));

        long exp = parseFragment(fragment)[0];
        String sig = sigFromFragment(fragment);

        assertDoesNotThrow(() -> signer.verify("file-123", exp, sig));
    }

    // S2
    @Test
    void expired_throws() {
        SignedUrlSigner signer = newSigner();
        long pastExp = FIXED_NOW.minus(Duration.ofSeconds(1)).getEpochSecond();
        // produce a valid sig for the past exp
        String fragment = signer.sign("file-123",
                Instant.ofEpochSecond(pastExp));
        String sig = sigFromFragment(fragment);

        assertThrows(SignedUrlExpiredException.class,
                () -> signer.verify("file-123", pastExp, sig));
    }

    // S3
    @Test
    void tamperedSignature_throwsInvalidSignature() {
        SignedUrlSigner signer = newSigner();
        String fragment = signer.sign("file-123", FIXED_NOW.plus(Duration.ofHours(1)));
        long exp = parseFragment(fragment)[0];
        String sig = sigFromFragment(fragment);
        String tampered = "A" + sig.substring(1); // flip one char

        assertThrows(SignedUrlInvalidSignatureException.class,
                () -> signer.verify("file-123", exp, tampered));
    }

    // S4
    @Test
    void differentFileKey_throwsInvalidSignature() {
        SignedUrlSigner signer = newSigner();
        String fragment = signer.sign("file-123", FIXED_NOW.plus(Duration.ofHours(1)));
        long exp = parseFragment(fragment)[0];
        String sig = sigFromFragment(fragment);

        assertThrows(SignedUrlInvalidSignatureException.class,
                () -> signer.verify("file-456", exp, sig));
    }

    // S5
    @Test
    void differentExp_throwsInvalidSignature() {
        SignedUrlSigner signer = newSigner();
        String fragment = signer.sign("file-123", FIXED_NOW.plus(Duration.ofHours(1)));
        String sig = sigFromFragment(fragment);
        long fakeExp = FIXED_NOW.plus(Duration.ofHours(2)).getEpochSecond();

        assertThrows(SignedUrlInvalidSignatureException.class,
                () -> signer.verify("file-123", fakeExp, sig));
    }

    // S6
    @Test
    void malformedBase64_throwsInvalidSignature() {
        SignedUrlSigner signer = newSigner();
        long exp = FIXED_NOW.plus(Duration.ofHours(1)).getEpochSecond();

        assertThrows(SignedUrlInvalidSignatureException.class,
                () -> signer.verify("file-123", exp, "!!!not-base64!!!"));
    }

    // S7
    @Test
    void constructor_nullSecret_throws() {
        assertThrows(NullPointerException.class, () -> new SignedUrlSigner(null));
    }

    // S8
    @Test
    void constructor_shortSecret_throws() {
        assertThrows(IllegalArgumentException.class,
                () -> new SignedUrlSigner(new byte[15]));
    }

    // S8b — exactly 16 bytes allowed
    @Test
    void constructor_minLengthSecret_ok() {
        assertDoesNotThrow(() -> new SignedUrlSigner(new byte[16]));
    }

    // S9
    @Test
    void constructor_nullClock_throws() {
        assertThrows(NullPointerException.class,
                () -> new SignedUrlSigner(SECRET, null));
    }

    // S10
    @Test
    void sign_nullArgs_throw() {
        SignedUrlSigner signer = newSigner();
        assertAll(
                () -> assertThrows(NullPointerException.class,
                        () -> signer.sign(null, FIXED_NOW)),
                () -> assertThrows(NullPointerException.class,
                        () -> signer.sign("key", null))
        );
    }

    @Test
    void sign_invalidFileKey_throws() {
        SignedUrlSigner signer = newSigner();
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> signer.sign("", FIXED_NOW.plus(Duration.ofHours(1)))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> signer.sign("file|123", FIXED_NOW.plus(Duration.ofHours(1)))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> signer.sign("file\n123", FIXED_NOW.plus(Duration.ofHours(1))))
        );
    }

    // S11
    @Test
    void verify_nullArgs_throw() {
        SignedUrlSigner signer = newSigner();
        assertAll(
                () -> assertThrows(NullPointerException.class,
                        () -> signer.verify(null, 0L, "sig")),
                () -> assertThrows(NullPointerException.class,
                        () -> signer.verify("key", 0L, null))
        );
    }

    // S12
    @Test
    void clockInjection_controlsExpiry() {
        // Use a fake clock that jumps forward 2 hours between sign and verify
        MutableClock clock = new MutableClock(FIXED_NOW);
        SignedUrlSigner signer = new SignedUrlSigner(SECRET, clock);

        String fragment = signer.sign("file-123", FIXED_NOW.plus(Duration.ofHours(1)));
        long exp = parseFragment(fragment)[0];
        String sig = sigFromFragment(fragment);

        // at sign time → valid
        assertDoesNotThrow(() -> signer.verify("file-123", exp, sig));

        // advance clock past exp
        clock.now = FIXED_NOW.plus(Duration.ofHours(2));
        assertThrows(SignedUrlExpiredException.class,
                () -> signer.verify("file-123", exp, sig));
    }

    // S13
    @Test
    void fragmentFormat_hasExpAndSig() {
        SignedUrlSigner signer = newSigner();
        String fragment = signer.sign("file-123", FIXED_NOW.plus(Duration.ofHours(1)));

        assertTrue(fragment.startsWith("exp="));
        assertTrue(fragment.contains("&sig="));
    }

    // S14 — caller-supplied exp outside Instant's range must not escape as DateTimeException
    @Test
    void verify_maxLongExp_throwsInvalidSignature_notDateTimeException() {
        SignedUrlSigner signer = newSigner();
        String sig = sigFromFragment(signer.sign("file-123", FIXED_NOW.plus(Duration.ofHours(1))));

        assertThrows(SignedUrlInvalidSignatureException.class,
                () -> signer.verify("file-123", Long.MAX_VALUE, sig));
    }

    @Test
    void verify_justAboveInstantMax_throwsInvalidSignature() {
        SignedUrlSigner signer = newSigner();
        long exp = Instant.MAX.getEpochSecond() + 1;

        assertThrows(SignedUrlInvalidSignatureException.class,
                () -> signer.verify("file-123", exp, "AAAA"));
    }

    @Test
    void verify_minLongExp_throwsExpired_withReadableMessage() {
        SignedUrlSigner signer = newSigner();

        SignedUrlExpiredException ex = assertThrows(SignedUrlExpiredException.class,
                () -> signer.verify("file-123", Long.MIN_VALUE, "AAAA"));
        assertTrue(ex.getMessage().contains(String.valueOf(Long.MIN_VALUE)));
    }

    @Test
    void verify_negativeExpInRange_throwsExpired() {
        SignedUrlSigner signer = newSigner();

        SignedUrlExpiredException ex = assertThrows(SignedUrlExpiredException.class,
                () -> signer.verify("file-123", -1, "AAAA"));
        assertTrue(ex.getMessage().contains("1969-12-31T23:59:59Z"));
    }

    // Boundary semantics preserved: exp is a whole second; expired once "now" passes it.
    @Test
    void verify_expEqualsNow_exactSecond_isValid() {
        SignedUrlSigner signer = newSigner(); // FIXED_NOW has 0 nanos
        long exp = FIXED_NOW.getEpochSecond();
        String sig = sigFromFragment(signer.sign("file-123", FIXED_NOW));

        assertDoesNotThrow(() -> signer.verify("file-123", exp, sig));
    }

    @Test
    void verify_expEqualsNowSecond_withNanosElapsed_isExpired() {
        Instant nowWithNanos = FIXED_NOW.plusNanos(1);
        SignedUrlSigner signer = new SignedUrlSigner(SECRET, Clock.fixed(nowWithNanos, ZoneOffset.UTC));
        long exp = FIXED_NOW.getEpochSecond();
        String sig = sigFromFragment(signer.sign("file-123", FIXED_NOW));

        assertThrows(SignedUrlExpiredException.class,
                () -> signer.verify("file-123", exp, sig));
    }

    @Test
    void verify_farFutureValidSignature_ok() {
        SignedUrlSigner signer = newSigner();
        Instant far = Instant.parse("9999-12-31T23:59:59Z");
        String fragment = signer.sign("file-123", far);

        assertDoesNotThrow(() -> signer.verify("file-123", far.getEpochSecond(), sigFromFragment(fragment)));
    }

    // --- helper ---

    private static final class MutableClock extends Clock {
        Instant now;
        MutableClock(Instant start) { this.now = start; }
        @Override public Instant instant() { return now; }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId z) { return this; }
    }
}
