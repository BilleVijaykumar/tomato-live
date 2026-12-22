package com.tomato.live.payment;

import com.tomato.live.common.ApiException;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Verifies Stripe-style HMAC-SHA256 webhook signatures:
 * X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>
 */
@Component
public class HmacSignatureVerifier {

    private static final String HMAC_SHA256 = "HmacSHA256";

    public void verify(String signatureHeader, String rawBody, String secret, long toleranceSeconds, Instant now) {
        if (secret == null || secret.isBlank()) {
            throw ApiException.unauthorized("WEBHOOK_SECRET_NOT_CONFIGURED",
                    "Payment webhook secret is not configured");
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw ApiException.unauthorized("MISSING_SIGNATURE", "Missing X-Signature header");
        }

        Long timestamp = null;
        String providedV1 = null;

        for (String part : signatureHeader.split(",")) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq <= 0 || eq == trimmed.length() - 1) {
                continue;
            }
            String key = trimmed.substring(0, eq).trim();
            String value = trimmed.substring(eq + 1).trim();
            if ("t".equals(key)) {
                try {
                    timestamp = Long.parseLong(value);
                } catch (NumberFormatException ex) {
                    throw ApiException.unauthorized("INVALID_SIGNATURE_TIMESTAMP",
                            "Webhook signature timestamp is invalid");
                }
            } else if ("v1".equals(key)) {
                providedV1 = value.toLowerCase();
            }
        }

        if (timestamp == null || providedV1 == null) {
            throw ApiException.unauthorized("MALFORMED_SIGNATURE",
                    "X-Signature must contain both t=<unix seconds> and v1=<hex hmac>");
        }

        long ageSeconds = Math.abs(now.getEpochSecond() - timestamp);
        if (ageSeconds > toleranceSeconds) {
            throw ApiException.unauthorized("WEBHOOK_TIMESTAMP_EXPIRED",
                    "Webhook signature timestamp is outside the allowed tolerance window");
        }

        String expectedHex = computeSignature(secret, timestamp, rawBody);
        boolean matches = MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                providedV1.getBytes(StandardCharsets.UTF_8)
        );
        if (!matches) {
            throw ApiException.unauthorized("INVALID_SIGNATURE", "Webhook HMAC signature verification failed");
        }
    }

    public static String computeSignature(String secret, long timestampSeconds, String rawBody) {
        String signedPayload = timestampSeconds + "." + rawBody;
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            byte[] digest = mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", ex);
        }
    }
}
