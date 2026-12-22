package com.tomato.live.rider;

import com.tomato.live.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "riders")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Rider extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, unique = true)
    private UUID userId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false)
    @Builder.Default
    private int capacity = 2;

    @Column(name = "active_order_count", nullable = false)
    @Builder.Default
    private int activeOrderCount = 0;

    @Column(nullable = false)
    @Builder.Default
    private boolean online = false;

    @Column(nullable = false)
    @Builder.Default
    private boolean available = true;

    @Column(name = "last_lat")
    private Double lastLat;

    @Column(name = "last_lng")
    private Double lastLng;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Version
    private Long version;

    public boolean hasCapacity() {
        return activeOrderCount < capacity;
    }

    public boolean isOnlineAndFresh(Instant now, int offlineThresholdSeconds) {
        if (!online || lastSeenAt == null) {
            return false;
        }
        return lastSeenAt.plusSeconds(offlineThresholdSeconds).isAfter(now);
    }
}
