package com.tomato.live.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "tomato.dispatch", name = "kafka-enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class DispatchConsumer {

    private final DispatchService dispatchService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = "${tomato.dispatch.kafka-topic:tomato.order.dispatch}",
            groupId = "${tomato.dispatch.consumer-group:tomato-dispatch-workers}",
            concurrency = "3"
    )
    public void consume(String payload) {
        try {
            OfferDtos.DispatchMessage message = objectMapper.readValue(payload, OfferDtos.DispatchMessage.class);
            log.debug("Consumed dispatch job orderId={} reason={}", message.orderId(), message.reason());
            dispatchService.dispatchOrder(message.orderId());
        } catch (Exception ex) {
            log.error("Error processing dispatch Kafka message: {}", ex.getMessage(), ex);
        }
    }
}
