package com.tomato.live.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConfigurationProperties(prefix = "tomato")
@Getter
@Setter
public class AppProperties {

    private final Jwt jwt = new Jwt();
    private final Dispatch dispatch = new Dispatch();
    private final Location location = new Location();
    private final Payment payment = new Payment();
    private final Eval eval = new Eval();
    private final Support support = new Support();
    private final RateLimit rateLimit = new RateLimit();
    private final Eta eta = new Eta();

    @Getter
    @Setter
    public static class Jwt {
        private String secret = "change-me-in-production-must-be-at-least-32-bytes-long-secret-key";
        private long expirationSeconds = 86400;
        private String issuer = "tomato-live";
    }

    @Getter
    @Setter
    public static class Dispatch {
        private List<Double> searchRadiiKm = List.of(2.0, 5.0, 10.0);
        private double radiusKm = 5.0;
        private double maxRadiusKm = 15.0;
        private double batchRadiusKm = 2.0;
        private int offerTimeoutSeconds = 30;
        private long sweepIntervalMs = 2000;
        private String kafkaTopic = "tomato.order.dispatch";
        private String dlqTopic = "tomato.order.dispatch.dlq";
        private String consumerGroup = "tomato-dispatch-workers";
        private boolean kafkaEnabled = true;
        private int maxCandidatesPerWave = 50;
    }

    @Getter
    @Setter
    public static class Location {
        private int offlineThresholdSeconds = 60;
        private long cleanupIntervalMs = 15000;
        private double maxRealisticSpeedKmh = 160.0;
        private double minJumpCheckDistanceKm = 0.5;
        private String geoKey = "riders:geo";
        private String lastSeenKey = "riders:last_seen";
        private String metaPrefix = "riders:meta:";
    }

    @Getter
    @Setter
    public static class Payment {
        private String webhookSecret = "";
        private long toleranceSeconds = 300;
    }

    @Getter
    @Setter
    public static class Eval {
        private boolean enabled = false;
    }

    @Getter
    @Setter
    public static class Support {
        private String llmApiUrl = "";
        private String llmApiKey = "";
        private String llmModel = "gpt-4o-mini";
        private int lateThresholdMinutes = 35;
    }

    @Getter
    @Setter
    public static class RateLimit {
        private boolean enabled = true;
        private int requestsPerMinute = 6000;
    }

    @Getter
    @Setter
    public static class Eta {
        private double averageSpeedKmh = 24.0;
        private double roadDistanceMultiplier = 1.3;
        private int pickupBufferMinutes = 3;
        private int surgePenaltyPerOrderMinutes = 1;
        private int maxSurgePenaltyMinutes = 10;
    }
}
