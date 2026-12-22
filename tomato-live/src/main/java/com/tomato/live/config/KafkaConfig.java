package com.tomato.live.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
@ConditionalOnProperty(prefix = "tomato.dispatch", name = "kafka-enabled", havingValue = "true", matchIfMissing = true)
public class KafkaConfig {

    @Bean
    public NewTopic dispatchTopic(AppProperties properties) {
        return TopicBuilder.name(properties.getDispatch().getKafkaTopic())
                .partitions(6)
                .replicas(1)
                .build();
    }
}
