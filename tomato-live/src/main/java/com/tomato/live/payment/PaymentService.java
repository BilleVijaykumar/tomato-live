package com.tomato.live.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.common.ApiException;
import com.tomato.live.config.AppProperties;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.PaymentStatus;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService {

    private final HmacSignatureVerifier signatureVerifier;
    private final PaymentEventRepository paymentEventRepository;
    private final OrderRepository orderRepository;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final AppProperties properties;
    private final PlatformTransactionManager transactionManager;

    public PaymentDtos.PaymentWebhookResponse processWebhook(String signatureHeader, String rawBody) {
        // 1. Verify HMAC-SHA256 signature and timestamp anti-replay window against exact raw body
        signatureVerifier.verify(
                signatureHeader,
                rawBody,
                properties.getPayment().getWebhookSecret(),
                properties.getPayment().getToleranceSeconds(),
                Instant.now()
        );

        // 2. Parse & validate JSON payload after signature verification
        PaymentDtos.PaymentWebhookPayload payload = parseAndValidate(rawBody);
        String payloadHash = sha256Hex(rawBody);

        // 3. Fast idempotency check
        if (paymentEventRepository.existsByEventId(payload.id())) {
            log.info("Duplicate payment webhook ignored eventId={}", payload.id());
            return new PaymentDtos.PaymentWebhookResponse(
                    "duplicate", payload.id(), payload.data().orderId(), "ALREADY_PROCESSED");
        }

        // 4. Process atomically inside transaction with Order row lock
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        try {
            return tx.execute(status -> {
                Order order = orderRepository.findByIdForUpdate(payload.data().orderId())
                        .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND",
                                "Order not found: " + payload.data().orderId()));

                BigDecimal expected = order.getTotal().setScale(2, RoundingMode.HALF_UP);
                BigDecimal received = payload.data().amount().setScale(2, RoundingMode.HALF_UP);
                if (expected.compareTo(received) != 0) {
                    throw ApiException.badRequest("PAYMENT_AMOUNT_MISMATCH",
                            "Payment amount (" + received + ") does not match order total (" + expected + ")");
                }

                PaymentEvent event = PaymentEvent.builder()
                        .eventId(payload.id())
                        .orderId(order.getId())
                        .eventType(payload.type())
                        .amount(received)
                        .processedAt(Instant.now())
                        .payloadHash(payloadHash)
                        .build();
                paymentEventRepository.saveAndFlush(event);

                switch (payload.type()) {
                    case "payment.succeeded" -> {
                        if (order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
                            order.setPaymentStatus(PaymentStatus.SUCCEEDED);
                            order.setPaidAt(Instant.now());
                        }
                    }
                    case "payment.failed" -> {
                        if (order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
                            order.setPaymentStatus(PaymentStatus.FAILED);
                        }
                    }
                    default -> log.info("Recorded unhandled payment webhook type={} eventId={}",
                            payload.type(), payload.id());
                }

                log.info("Processed payment webhook eventId={} type={} orderId={} amount={} paymentStatus={}",
                        payload.id(), payload.type(), order.getId(), received, order.getPaymentStatus());

                return new PaymentDtos.PaymentWebhookResponse(
                        "processed", payload.id(), order.getId(), order.getPaymentStatus().name());
            });
        } catch (DataIntegrityViolationException ex) {
            // Concurrent duplicate webhook event won unique event_id constraint
            log.info("Concurrent duplicate payment webhook handled eventId={}", payload.id());
            return new PaymentDtos.PaymentWebhookResponse(
                    "duplicate", payload.id(), payload.data().orderId(), "ALREADY_PROCESSED");
        }
    }

    private PaymentDtos.PaymentWebhookPayload parseAndValidate(String rawBody) {
        final PaymentDtos.PaymentWebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, PaymentDtos.PaymentWebhookPayload.class);
        } catch (Exception ex) {
            throw ApiException.badRequest("MALFORMED_WEBHOOK_PAYLOAD", "Invalid payment webhook JSON payload");
        }

        Set<ConstraintViolation<PaymentDtos.PaymentWebhookPayload>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(v -> v.getPropertyPath() + " " + v.getMessage())
                    .collect(Collectors.joining("; "));
            throw ApiException.badRequest("INVALID_WEBHOOK_PAYLOAD", message);
        }
        return payload;
    }

    private String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }
}
