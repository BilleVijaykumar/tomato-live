package com.tomato.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.dispatch.DeliveryOffer;
import com.tomato.live.dispatch.DeliveryOfferRepository;
import com.tomato.live.dispatch.DispatchService;
import com.tomato.live.dispatch.OfferStatus;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.payment.HmacSignatureVerifier;
import com.tomato.live.rider.Rider;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestLocationStoreConfig.class)
class DispatchEdgeCasesIntegrationTest {

    private static final String WEBHOOK_SECRET = "whsec_aiopen_r2_test";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private TestLocationStoreConfig.InMemoryLocationStore locationStore;
    @Autowired private OrderRepository orderRepository;
    @Autowired private RiderRepository riderRepository;
    @Autowired private DeliveryOfferRepository offerRepository;
    @Autowired private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        locationStore.clear();
    }

    @Test
    void selectsZeroDistanceRiderAndBreaksIdenticalCoordinateTiesDeterministically() throws Exception {
        JsonNode actors = createActors(2, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();
        UUID r1 = UUID.fromString(actors.path("riders").get(0).path("id").asText());
        String t1 = actors.path("riders").get(0).path("token").asText();
        UUID r2 = UUID.fromString(actors.path("riders").get(1).path("id").asText());
        String t2 = actors.path("riders").get(1).path("token").asText();

        // Both riders at EXACT restaurant coordinates (0.0 km distance!)
        ping(r1.toString(), t1, 12.9716, 77.5946, null);
        ping(r2.toString(), t2, 12.9716, 77.5946, null);

        UUID expectedWinner = List.of(r1, r2).stream().min(Comparator.naturalOrder()).orElseThrow();
        UUID orderId = UUID.fromString(createAcceptedOrder(custToken, restToken, restId, "180.00"));
        mockMvc.perform(post("/api/orders/" + orderId + "/ready")
                        .header("Authorization", "Bearer " + restToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));

        // Marking ready twice must be rejected
        mockMvc.perform(post("/api/orders/" + orderId + "/ready")
                        .header("Authorization", "Bearer " + restToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ILLEGAL_STATE_TRANSITION"));

        dispatchService.dispatchOrder(orderId);
        DeliveryOffer offer = offerRepository.findPendingOffersForOrder(orderId).get(0);
        assertThat(offer.getRiderId()).isEqualTo(expectedWinner);
        assertThat(offer.getDistanceKm()).isEqualTo(0.0);
    }

    @Test
    void progressiveRadiusExpansionAndOutOfRangeFailureReasonWork() throws Exception {
        JsonNode actors = createActors(1, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();
        String riderId = actors.path("riders").get(0).path("id").asText();
        String riderToken = actors.path("riders").get(0).path("token").asText();

        // Rider far outside 10 km max radius (~50 km away)
        ping(riderId, riderToken, 13.4500, 77.5946, null);

        UUID orderId = UUID.fromString(createAcceptedOrder(custToken, restToken, restId, "210.00"));
        mockMvc.perform(post("/api/orders/" + orderId + "/ready")
                        .header("Authorization", "Bearer " + restToken))
                .andExpect(status().isOk());

        dispatchService.dispatchOrder(orderId);
        Order waiting = orderRepository.findById(orderId).orElseThrow();
        assertThat(waiting.getAssignedRiderId()).isNull();
        assertThat(waiting.getDispatchFailureReason()).isEqualTo("NO_RIDERS_WITHIN_RADIUS");
        assertThat(waiting.getDispatchAttempts()).isGreaterThanOrEqualTo(1);

        // Status diagnostics endpoint exposes failure reason
        mockMvc.perform(get("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dispatch_failure_reason").value("NO_RIDERS_WITHIN_RADIUS"));

        // Move rider to ~4 km (outside initial 2 km, inside second 5 km tier)
        ping(riderId, riderToken, 13.0076, 77.5946, null);
        dispatchService.dispatchOrder(orderId);
        assertThat(offerRepository.findPendingOffersForOrder(orderId))
                .hasSize(1)
                .first()
                .extracting(DeliveryOffer::getRiderId)
                .isEqualTo(UUID.fromString(riderId));
    }

    @Test
    void rejectsInvalidOutOfOrderAndDuplicatesIdempotentlyAndFlagsGpsJumps() throws Exception {
        JsonNode actors = createActors(1, 0, 0, 2);
        String riderId = actors.path("riders").get(0).path("id").asText();
        String riderToken = actors.path("riders").get(0).path("token").asText();

        // Invalid coordinates rejected
        mockMvc.perform(post("/api/riders/" + riderId + "/location")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":95.0,\"lng\":77.5}"))
                .andExpect(status().isBadRequest());

        Instant tNew = Instant.now().minusSeconds(2);
        Instant tOld = tNew.minusSeconds(10);

        // Fresh valid ping
        mockMvc.perform(post("/api/riders/" + riderId + "/location")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":12.9716,\"lng\":77.5946,\"timestamp\":\"" + tNew + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.suspiciousJump").value(false));

        // Duplicate ping ignored idempotently
        mockMvc.perform(post("/api/riders/" + riderId + "/location")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":12.9716,\"lng\":77.5946,\"timestamp\":\"" + tNew + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        // Out-of-order older ping rejected with 409 and never overwrites newer location
        mockMvc.perform(post("/api/riders/" + riderId + "/location")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":13.0000,\"lng\":77.6000,\"timestamp\":\"" + tOld + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUT_OF_ORDER_LOCATION"));

        // Unrealistic teleport jump flagged
        Instant tJump = tNew.plusSeconds(1);
        mockMvc.perform(post("/api/riders/" + riderId + "/location")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":13.5000,\"lng\":77.5946,\"timestamp\":\"" + tJump + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suspiciousJump").value(true));
    }

    @Test
    void aliasEndpointsRejectReassignAndUnavailableRiderBlockedOnAccept() throws Exception {
        JsonNode actors = createActors(2, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();
        UUID r1 = UUID.fromString(actors.path("riders").get(0).path("id").asText());
        String t1 = actors.path("riders").get(0).path("token").asText();
        UUID r2 = UUID.fromString(actors.path("riders").get(1).path("id").asText());
        String t2 = actors.path("riders").get(1).path("token").asText();

        ping(r1.toString(), t1, 12.9717, 77.5947, null);
        ping(r2.toString(), t2, 12.9780, 77.5990, null);

        UUID orderId = UUID.fromString(createAcceptedOrder(custToken, restToken, restId, "190.00"));
        mockMvc.perform(post("/api/orders/" + orderId + "/ready")
                        .header("Authorization", "Bearer " + restToken))
                .andExpect(status().isOk());

        dispatchService.dispatchOrder(orderId);
        DeliveryOffer firstOffer = offerRepository.findPendingOffersForOrder(orderId).get(0);
        String firstToken = firstOffer.getRiderId().equals(r1) ? t1 : t2;
        UUID secondRiderId = firstOffer.getRiderId().equals(r1) ? r2 : r1;
        String secondToken = firstOffer.getRiderId().equals(r1) ? t2 : t1;

        // Reject via compatible alias POST /api/offers/{offerId}/reject
        mockMvc.perform(post("/api/offers/" + firstOffer.getId() + "/reject")
                        .header("Authorization", "Bearer " + firstToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        dispatchService.dispatchOrder(orderId);
        DeliveryOffer secondOffer = offerRepository.findPendingOffersForOrder(orderId).get(0);
        assertThat(secondOffer.getRiderId()).isEqualTo(secondRiderId);

        // Rider becomes unavailable right before accepting -> 409 RIDER_UNAVAILABLE
        mockMvc.perform(patch("/api/riders/" + secondRiderId + "/availability")
                        .header("Authorization", "Bearer " + secondToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"available\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/offers/" + secondOffer.getId() + "/accept")
                        .header("Authorization", "Bearer " + secondToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDER_UNAVAILABLE"));
    }

    @Test
    void enforcesCapacityOfTwoUnderConcurrentAcceptsAndDuplicateAcceptIsIdempotent() throws Exception {
        JsonNode actors = createActors(1, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();
        UUID riderId = UUID.fromString(actors.path("riders").get(0).path("id").asText());
        String riderToken = actors.path("riders").get(0).path("token").asText();

        ping(riderId.toString(), riderToken, 12.9717, 77.5947, null);

        List<DeliveryOffer> offers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            UUID oid = UUID.fromString(createAcceptedOrder(custToken, restToken, restId, "100.00"));
            mockMvc.perform(post("/api/orders/" + oid + "/ready")
                            .header("Authorization", "Bearer " + restToken))
                    .andExpect(status().isOk());
            offers.add(offerRepository.saveAndFlush(DeliveryOffer.builder()
                    .orderId(oid)
                    .riderId(riderId)
                    .status(OfferStatus.PENDING)
                    .distanceKm(0.2)
                    .offeredAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(30))
                    .build()));
        }

        ExecutorService pool = Executors.newFixedThreadPool(5);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        AuthenticatedUser principal = new AuthenticatedUser(riderId, "r@test", Role.RIDER, riderId);

        List<Future<?>> futures = new ArrayList<>();
        for (DeliveryOffer o : offers) {
            futures.add(pool.submit(() -> {
                try {
                    latch.await(10, TimeUnit.SECONDS);
                    dispatchService.acceptOffer(riderId, o.getId(), principal);
                    accepted.incrementAndGet();
                } catch (Exception ex) {
                    rejected.incrementAndGet();
                }
            }));
        }

        latch.countDown();
        for (Future<?> f : futures) f.get(15, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertThat(accepted.get()).isEqualTo(2);
        assertThat(rejected.get()).isEqualTo(3);

        Rider rider = riderRepository.findById(riderId).orElseThrow();
        assertThat(rider.getActiveOrderCount()).isEqualTo(2);

        // Duplicate acceptance replay for an already accepted offer does NOT double-increment load
        DeliveryOffer alreadyAccepted = offers.stream()
                .map(o -> offerRepository.findById(o.getId()).orElseThrow())
                .filter(o -> o.getStatus() == OfferStatus.ACCEPTED)
                .findFirst().orElseThrow();

        mockMvc.perform(post("/api/offers/" + alreadyAccepted.getId() + "/accept")
                        .header("Authorization", "Bearer " + riderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rider_active_orders").value(2));
    }

    @Test
    void cancelledOrderCannotBeAcceptedAndDoubleDeliveryRejected() throws Exception {
        JsonNode actors = createActors(1, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();
        UUID riderId = UUID.fromString(actors.path("riders").get(0).path("id").asText());
        String riderToken = actors.path("riders").get(0).path("token").asText();

        ping(riderId.toString(), riderToken, 12.9717, 77.5947, null);
        UUID orderId = UUID.fromString(createAcceptedOrder(custToken, restToken, restId, "160.00"));
        mockMvc.perform(post("/api/orders/" + orderId + "/ready")
                        .header("Authorization", "Bearer " + restToken))
                .andExpect(status().isOk());

        DeliveryOffer offer = offerRepository.saveAndFlush(DeliveryOffer.builder()
                .orderId(orderId)
                .riderId(riderId)
                .status(OfferStatus.PENDING)
                .distanceKm(0.1)
                .offeredAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(30))
                .build());

        // Cancel order during dispatch
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/offers/" + offer.getId() + "/accept")
                        .header("Authorization", "Bearer " + riderToken))
                .andExpect(status().isConflict());

        // Delivering twice rejected & capacity released exactly once
        UUID o2 = UUID.fromString(createAcceptedOrder(custToken, restToken, restId, "170.00"));
        mockMvc.perform(post("/api/orders/" + o2 + "/ready")
                        .header("Authorization", "Bearer " + restToken))
                .andExpect(status().isOk());
        DeliveryOffer offer2 = offerRepository.saveAndFlush(DeliveryOffer.builder()
                .orderId(o2).riderId(riderId).status(OfferStatus.PENDING).distanceKm(0.1)
                .offeredAt(Instant.now()).expiresAt(Instant.now().plusSeconds(30)).build());
        mockMvc.perform(post("/api/offers/" + offer2.getId() + "/accept")
                        .header("Authorization", "Bearer " + riderToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orders/" + o2 + "/status")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PICKED_UP\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orders/" + o2 + "/status")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orders/" + o2 + "/status")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ILLEGAL_STATE_TRANSITION"));
        assertThat(riderRepository.findById(riderId).orElseThrow().getActiveOrderCount()).isEqualTo(0);
    }

    @Test
    void indiranagarKoramangalaOfflineMatchingAndGoOfflineReassigns() throws Exception {
        // Shared demo coordinates matching frontend CITY_LOCATIONS
        final double INDIRANAGAR_LAT = 12.9716, INDIRANAGAR_LNG = 77.5946;
        final double KORAMANGALA_LAT = 12.9352, KORAMANGALA_LNG = 77.6245;

        JsonNode actors = createActors(3, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();

        String riderAId = actors.path("riders").get(0).path("id").asText(); // Indiranagar, Online, Available
        String riderAToken = actors.path("riders").get(0).path("token").asText();
        String riderBId = actors.path("riders").get(1).path("id").asText(); // Koramangala, Online, Available
        String riderBToken = actors.path("riders").get(1).path("token").asText();
        String riderCId = actors.path("riders").get(2).path("id").asText(); // Indiranagar, Offline
        String riderCToken = actors.path("riders").get(2).path("token").asText();

        ping(riderAId, riderAToken, INDIRANAGAR_LAT, INDIRANAGAR_LNG, null);
        ping(riderBId, riderBToken, KORAMANGALA_LAT, KORAMANGALA_LNG, null);
        // Rider C pings Indiranagar then explicitly goes OFFLINE immediately
        ping(riderCId, riderCToken, INDIRANAGAR_LAT, INDIRANAGAR_LNG, null);
        mockMvc.perform(delete("/api/riders/" + riderCId + "/location")
                        .header("Authorization", "Bearer " + riderCToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.online").value(false));

        // Verify Rider C is offline in DB
        assertThat(riderRepository.findById(UUID.fromString(riderCId)).orElseThrow().isOnline()).isFalse();

        // Customer places order with Indiranagar delivery address; restaurant accepts & marks READY
        String orderId = createAcceptedOrder(custToken, restToken, restId, "350.00");
        mockMvc.perform(post("/api/orders/" + orderId + "/ready")
                        .header("Authorization", "Bearer " + restToken))
                .andExpect(status().isOk());

        // 1. Dispatch (async worker may already have run on READY) must pick Rider A (Indiranagar nearest), never Rider C (offline)
        dispatchService.dispatchOrder(UUID.fromString(orderId));
        DeliveryOffer firstOffer = offerRepository.findPendingOffersForOrder(UUID.fromString(orderId))
                .stream().findFirst().orElseThrow();
        assertThat(firstOffer.getRiderId()).isEqualTo(UUID.fromString(riderAId));

        // Verify enriched offer payload on GET /api/riders/{id}/offers
        mockMvc.perform(get("/api/riders/" + riderAId + "/offers")
                        .header("Authorization", "Bearer " + riderAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers[0].offer_id").value(firstOffer.getId().toString()))
                .andExpect(jsonPath("$.offers[0].order_id").value(orderId))
                .andExpect(jsonPath("$.offers[0].restaurant_name").isNotEmpty())
                .andExpect(jsonPath("$.offers[0].order_total").value(350.00))
                .andExpect(jsonPath("$.offers[0].delivery_distance_km").isNumber());

        // 2. Rider A goes offline AFTER receiving offer -> accepting fails with 409 and cancels offer
        mockMvc.perform(delete("/api/riders/" + riderAId + "/location")
                        .header("Authorization", "Bearer " + riderAToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/riders/" + riderAId + "/offers/" + firstOffer.getId() + "/accept")
                        .header("Authorization", "Bearer " + riderAToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RIDER_UNAVAILABLE"));

        // 3. Next dispatch (async reassignment may already have run) must select Rider B (Koramangala, ~5.2 km, within 10 km max radius), never Rider C
        dispatchService.dispatchOrder(UUID.fromString(orderId));
        DeliveryOffer secondOffer = offerRepository.findPendingOffersForOrder(UUID.fromString(orderId))
                .stream().findFirst().orElseThrow();
        assertThat(secondOffer.getRiderId()).isEqualTo(UUID.fromString(riderBId));

        // 4. Rider B accepts, picks up, and delivers
        mockMvc.perform(post("/api/riders/" + riderBId + "/offers/" + secondOffer.getId() + "/accept")
                        .header("Authorization", "Bearer " + riderBToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + riderBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PICKED_UP\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + riderBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isOk());

        assertThat(riderRepository.findById(UUID.fromString(riderBId)).orElseThrow().getActiveOrderCount()).isZero();
        assertThat(orderRepository.findById(UUID.fromString(orderId)).orElseThrow().getAssignedRiderId())
                .isEqualTo(UUID.fromString(riderBId));
    }

    // --- helpers ---

    private JsonNode createActors(int riders, int restaurants, int customers, int capacity) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"riders":%d,"restaurants":%d,"customers":%d,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":%d}
                                """.formatted(riders, restaurants, customers, capacity)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private String createAcceptedOrder(String custToken, String restToken, String restId, String total) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","total":%s,"delivery_lat":12.9800,"delivery_lng":77.6000}
                                """.formatted(restId, total)))
                .andExpect(status().isCreated())
                .andReturn();
        String oid = objectMapper.readTree(res.getResponse().getContentAsString()).path("id").asText();

        String body = """
                {"id":"evt_%s","type":"payment.succeeded","data":{"order_id":"%s","amount":%s}}
                """.formatted(UUID.randomUUID(), oid, total).trim();
        long ts = Instant.now().getEpochSecond();
        String sig = "t=" + ts + ",v1=" + HmacSignatureVerifier.computeSignature(WEBHOOK_SECRET, ts, body);
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", sig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/orders/" + oid + "/status")
                        .header("Authorization", "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());
        return oid;
    }

    private void ping(String riderId, String token, double lat, double lng, Instant ts) throws Exception {
        String body = ts == null
                ? "{\"lat\":%s,\"lng\":%s}".formatted(lat, lng)
                : "{\"lat\":%s,\"lng\":%s,\"timestamp\":\"%s\"}".formatted(lat, lng, ts);
        mockMvc.perform(post("/api/riders/" + riderId + "/location")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }
}
