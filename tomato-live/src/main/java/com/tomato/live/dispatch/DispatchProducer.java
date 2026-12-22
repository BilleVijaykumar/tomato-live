package com.tomato.live.dispatch;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.config.AppProperties;
import com.tomato.live.order.OrderEvents;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * Publishes asynchronous dispatch jobs to Kafka after transaction commit.
 * Never performs dispatch logic inside the HTTP request thread.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DispatchProducer {

    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<KafkaTemplate<String, String>> kafkaTemplateProvider;
    private final ObjectProvider<DispatchService> dispatchServiceProvider;
    private final Executor dispatchExecutor;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderReady(OrderEvents.OrderReadyEvent event) {
        enqueueDispatch(event.orderId(), "ORDER_READY");
    }

    public void enqueueDispatch(UUID orderId, String reason) {
        OfferDtos.DispatchMessage message = new OfferDtos.DispatchMessage(orderId, Instant.now(), reason);
        KafkaTemplate<String, String> kafkaTemplate = kafkaTemplateProvider.getIfAvailable();

        if (properties.getDispatch().isKafkaEnabled() && kafkaTemplate != null) {
            try {
                String payload = objectMapper.writeValueAsString(message);
                String topic = properties.getDispatch().getKafkaTopic();
                kafkaTemplate.send(topic, orderId.toString(), payload)
                        .whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.warn("Kafka publish failed for orderId={} ({}), falling back to async worker",
                                        orderId, ex.getMessage());
                                dispatchAsyncFallback(orderId);
                            } else {
                                log.debug("Enqueued dispatch orderId={} reason={} partition={} offset={}",
                                        orderId, reason,
                                        result.getRecordMetadata().partition(),
                                        result.getRecordMetadata().offset());
                            }
                        });
                return;
            } catch (JsonProcessingException ex) {
                log.error("Failed to serialize dispatch message for orderId={}", orderId, ex);
                return;
            }
        }

        dispatchAsyncFallback(orderId);
    }

    private void dispatchAsyncFallback(UUID orderId) {
        dispatchExecutor.execute(() -> {
            DispatchService service = dispatchServiceProvider.getIfAvailable();
            if (service != null) {
                try {
                    service.dispatchOrder(orderId);
                } catch (Exception ex) {
                    log.error("Async fallback dispatch failed for orderId={}", orderId, ex);
                }
            }
        });
    }
}
