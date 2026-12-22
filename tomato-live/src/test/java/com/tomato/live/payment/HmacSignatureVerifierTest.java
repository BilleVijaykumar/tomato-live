package com.tomato.live.payment;

import com.tomato.live.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacSignatureVerifierTest {

    private final HmacSignatureVerifier verifier = new HmacSignatureVerifier();
    private final String secret = "whsec_aiopen_r2_test";
    private final String body = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"00000000-0000-0000-0000-000000000001\",\"amount\":250.00}}";

    @Test
    void acceptsValidSignatureWithinWindow() {
        Instant now = Instant.now();
        long ts = now.getEpochSecond();
        String sig = "t=" + ts + ",v1=" + HmacSignatureVerifier.computeSignature(secret, ts, body);

        assertThatCode(() -> verifier.verify(sig, body, secret, 300, now))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsTamperedBody() {
        Instant now = Instant.now();
        long ts = now.getEpochSecond();
        String sig = "t=" + ts + ",v1=" + HmacSignatureVerifier.computeSignature(secret, ts, body);
        String tampered = body.replace("250.00", "1.00");

        assertThatThrownBy(() -> verifier.verify(sig, tampered, secret, 300, now))
                .isInstanceOf(ApiException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE");
    }

    @Test
    void rejectsExpiredReplayTimestamp() {
        Instant now = Instant.now();
        long oldTs = now.minusSeconds(600).getEpochSecond();
        String sig = "t=" + oldTs + ",v1=" + HmacSignatureVerifier.computeSignature(secret, oldTs, body);

        assertThatThrownBy(() -> verifier.verify(sig, body, secret, 300, now))
                .isInstanceOf(ApiException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.UNAUTHORIZED, "WEBHOOK_TIMESTAMP_EXPIRED");
    }

    @Test
    void rejectsMissingOrMalformedHeader() {
        Instant now = Instant.now();
        assertThatThrownBy(() -> verifier.verify(null, body, secret, 300, now))
                .isInstanceOf(ApiException.class)
                .extracting("code")
                .isEqualTo("MISSING_SIGNATURE");

        assertThatThrownBy(() -> verifier.verify("v1=abcdef", body, secret, 300, now))
                .isInstanceOf(ApiException.class)
                .extracting("code")
                .isEqualTo("MALFORMED_SIGNATURE");
    }

    @Test
    void rejectsWrongSecret() {
        Instant now = Instant.now();
        long ts = now.getEpochSecond();
        String sig = "t=" + ts + ",v1=" + HmacSignatureVerifier.computeSignature("wrong_secret", ts, body);

        assertThatThrownBy(() -> verifier.verify(sig, body, secret, 300, now))
                .isInstanceOf(ApiException.class)
                .extracting("code")
                .isEqualTo("INVALID_SIGNATURE");
    }
}
