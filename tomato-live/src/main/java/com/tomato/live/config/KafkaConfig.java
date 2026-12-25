package com.tomato.live.config;

import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@ConditionalOnProperty(prefix = "tomato.dispatch", name = "kafka-enabled", havingValue = "true", matchIfMissing = true)
@Slf4j
public class KafkaConfig {

    @Bean
    public NewTopic dispatchTopic(AppProperties properties) {
        return TopicBuilder.name(properties.getDispatch().getKafkaTopic())
                .partitions(6)
                .replicas(1)
                .build();
    }

    @Bean
    public NewTopic dispatchDlqTopic(AppProperties properties) {
        return TopicBuilder.name(properties.getDispatch().getDlqTopic())
                .partitions(3)
                .replicas(1)
                .build();
    }

    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate,
                                                 AppProperties properties) {
        String dlqTopic = properties.getDispatch().getDlqTopic();
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, ex) -> {
                    log.error("Routing failed dispatch message key={} to DLQ={}: {}",
                            record.key(), dlqTopic, ex.getMessage());
                    return new TopicPartition(dlqTopic, -1);
                });
        // Retry 3 times with 1s backoff before routing to DLQ
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3L));
    }
}
