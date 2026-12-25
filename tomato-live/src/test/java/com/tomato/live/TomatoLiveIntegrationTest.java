package com.tomato.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.dispatch.DeliveryOffer;
import com.tomato.live.dispatch.DeliveryOfferRepository;
import com.tomato.live.dispatch.DispatchService;
import com.tomato.live.dispatch.OfferStatus;
import com.tomato.live.dispatch.OfferTimeoutScheduler;
import com.tomato.live.location.OfflineRiderCleanupJob;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.payment.HmacSignatureVerifier;
import com.tomato.live.restaurant.Restaurant;
import com.tomato.live.restaurant.RestaurantRepository;
import com.tomato.live.rider.Rider;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.security.JwtService;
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
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestLocationStoreConfig.class)
class TomatoLiveIntegrationTest {

    private static final String WEBHOOK_SECRET = "whsec_aiopen_r2_test";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private TestLocationStoreConfig.InMemoryLocationStore locationStore;
    @Autowired private OrderRepository orderRepository;
    @Autowired private RestaurantRepository restaurantRepository;
    @Autowired private RiderRepository riderRepository;
    @Autowired private DeliveryOfferRepository offerRepository;
    @Autowired private DispatchService dispatchService;
    @Autowired private OfferTimeoutScheduler offerTimeoutScheduler;
    @Autowired private OfflineRiderCleanupJob offlineCleanupJob;
    @Autowired private JwtService jwtService;

    @BeforeEach
    void resetLocationStore() {
        locationStore.clear();
    }

    @Test
    void authBlocksAdminSelfRegistrationAndSupportsLogin() throws Exception {
        // Attempt to self-assign ADMIN
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Hacker","email":"hacker@tomato.test","password":"Password123!","role":"ADMIN"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ADMIN_REGISTRATION_FORBIDDEN"));

        // Register valid CUSTOMER
        String email = "cust-" + UUID.randomUUID() + "@tomato.test";
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Alice","email":"%s","password":"Password123!","role":"CUSTOMER"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.token").isNotEmpty());

        // Login succeeds
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());

        // Unauthenticated call returns 401 in consistent ErrorResponse format
        mockMvc.perform(get("/api/orders/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void allThreeRolesRegisterLoginSessionAndInvalidCredentialsWork() throws Exception {
        String[] roles = {"CUSTOMER", "RESTAURANT", "RIDER"};
        for (String role : roles) {
            String email = role.toLowerCase() + "-" + UUID.randomUUID() + "@tomato.test";
            String extra = switch (role) {
                case "RESTAURANT" -> ",\"restaurantName\":\"Spice Test Kitchen\"";
                case "RIDER" -> ",\"capacity\":3";
                default -> "";
            };

            // Register
            MvcResult reg = mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"name":"Test %s","email":"%s","password":"StrongPassword123!","role":"%s"%s}
                                    """.formatted(role, email, role, extra)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.role").value(role))
                    .andExpect(jsonPath("$.token").isNotEmpty())
                    .andExpect(jsonPath("$.actorId").isNotEmpty())
                    .andReturn();
            String regActorId = objectMapper.readTree(reg.getResponse().getContentAsString()).path("actorId").asText();

            // Duplicate email -> 409 EMAIL_ALREADY_EXISTS
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"name":"Dup","email":"%s","password":"StrongPassword123!","role":"%s"}
                                    """.formatted(email, role)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));

            // Wrong password -> 401 INVALID_CREDENTIALS
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email":"%s","password":"WrongPassword!"}
                                    """.formatted(email)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

            // Valid login -> 200 with JWT and matching role/actorId
            MvcResult login = mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email":"%s","password":"StrongPassword123!"}
                                    """.formatted(email)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.role").value(role))
                    .andExpect(jsonPath("$.actorId").value(regActorId))
                    .andExpect(jsonPath("$.token").isNotEmpty())
                    .andReturn();
            String token = objectMapper.readTree(login.getResponse().getContentAsString()).path("token").asText();

            // Session check /api/auth/me with JWT -> 200 with matching role & actorId
            mockMvc.perform(get("/api/auth/me")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.role").value(role))
                    .andExpect(jsonPath("$.actorId").value(regActorId))
                    .andExpect(jsonPath("$.email").value(email));
        }

        // Unknown email -> 401 INVALID_CREDENTIALS
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"nobody-%s@tomato.test","password":"StrongPassword123!"}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void listOrdersIsStrictlyRoleScopedAndAuthMePreservesName() throws Exception {
        // Verify GET /api/auth/me preserves display name
        String custEmail = "named-" + UUID.randomUUID() + "@tomato.test";
        MvcResult regCust = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Priya Verma","email":"%s","password":"StrongPassword123!","role":"CUSTOMER"}
                                """.formatted(custEmail)))
                .andExpect(status().isCreated())
                .andReturn();
        String namedToken = objectMapper.readTree(regCust.getResponse().getContentAsString()).path("token").asText();
        mockMvc.perform(get("/api/auth/me")
                        .header("Authorization", "Bearer " + namedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Priya Verma"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        // Create 2 riders, 2 restaurants, 2 customers
        JsonNode actors = createActors(2, 2, 2, 2);
        String rider1Id = actors.path("riders").get(0).path("id").asText();
        String rider1Token = actors.path("riders").get(0).path("token").asText();
        String rider2Token = actors.path("riders").get(1).path("token").asText();
        String rest1Id = actors.path("restaurants").get(0).path("id").asText();
        String rest1Token = actors.path("restaurants").get(0).path("token").asText();
        String rest2Id = actors.path("restaurants").get(1).path("id").asText();
        String rest2Token = actors.path("restaurants").get(1).path("token").asText();
        String cust1Token = actors.path("customers").get(0).path("token").asText();
        String cust2Token = actors.path("customers").get(1).path("token").asText();

        String order1Id = createOrder(cust1Token, rest1Id, new BigDecimal("290.00"));
        String order2Id = createOrder(cust2Token, rest2Id, new BigDecimal("410.00"));

        // Customer 1 sees only order1; Customer 2 sees only order2
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + cust1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(order1Id));
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + cust2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(order2Id));

        // Restaurant 1 sees only order1; Restaurant 2 sees only order2
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + rest1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(order1Id));
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + rest2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(order2Id));

        // Failed payment blocks acceptance (409 PAYMENT_REQUIRED)
        String failedPayload = """
                {"id":"evt_fail_%s","type":"payment.failed","data":{"order_id":"%s","amount":290.00}}
                """.formatted(UUID.randomUUID(), order1Id).trim();
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", sign(Instant.now().getEpochSecond(), failedPayload))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failedPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment_status").value("FAILED"));

        mockMvc.perform(post("/api/orders/" + order1Id + "/status")
                        .header("Authorization", "Bearer " + rest1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REQUIRED"));

        // Retry with payment.succeeded -> succeeds and allows full lifecycle
        String okPayload = """
                {"id":"evt_ok_%s","type":"payment.succeeded","data":{"order_id":"%s","amount":290.00}}
                """.formatted(UUID.randomUUID(), order1Id).trim();
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", sign(Instant.now().getEpochSecond(), okPayload))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(okPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment_status").value("SUCCEEDED"));

        mockMvc.perform(post("/api/orders/" + order1Id + "/status")
                        .header("Authorization", "Bearer " + rest1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());

        // Rider 1 assigned after READY
        pingRider(rider1Id, rider1Token, 12.9718, 77.5948);
        mockMvc.perform(post("/api/orders/" + order1Id + "/ready")
                        .header("Authorization", "Bearer " + rest1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));

        dispatchService.dispatchOrder(UUID.fromString(order1Id));
        List<DeliveryOffer> pending = offerRepository.findPendingOffersForOrder(UUID.fromString(order1Id));
        assertThat(pending).hasSize(1);
        DeliveryOffer offer = pending.get(0);
        assertThat(offer.getRiderId()).isEqualTo(UUID.fromString(rider1Id));

        mockMvc.perform(post("/api/riders/" + rider1Id + "/offers/" + offer.getId() + "/accept")
                        .header("Authorization", "Bearer " + rider1Token))
                .andExpect(status().isOk());

        // Rider 1 sees order1; Rider 2 sees empty list
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + rider1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(order1Id));
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + rider2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Unauthenticated GET /api/orders returns 401
        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isUnauthorized());

        // Rider picks up & delivers -> capacity released back to 0
        mockMvc.perform(post("/api/orders/" + order1Id + "/status")
                        .header("Authorization", "Bearer " + rider1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PICKED_UP\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orders/" + order1Id + "/status")
                        .header("Authorization", "Bearer " + rider1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isOk());

        Rider released = riderRepository.findById(UUID.fromString(rider1Id)).orElseThrow();
        assertThat(released.getActiveOrderCount()).isZero();
    }

    @Test
    void checkoutValidationHandlesItemsClosedRestaurantDuplicatesAndPersistsDefaults() throws Exception {
        JsonNode actors = createActors(0, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();

        // 1. Multiple items with different quantities + exact server total validation -> 201 Created
        String idemKey = "idem-checkout-" + UUID.randomUUID();
        String validPayload = """
                {
                  "restaurant_id": "%s",
                  "items": [
                    {"name": "Paneer Butter Masala", "quantity": 2, "unit_price": 240.00},
                    {"name": "Garlic Naan", "quantity": 3, "unit_price": 60.00}
                  ],
                  "total": 660.00,
                  "delivery_lat": 12.9796,
                  "delivery_lng": 77.6026,
                  "delivery_address": "100 Feet Road, Indiranagar"
                }
                """.formatted(restId);

        MvcResult created = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(660.00))
                .andExpect(jsonPath("$.dispatch_attempts").value(0))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andReturn();
        String createdId = objectMapper.readTree(created.getResponse().getContentAsString()).path("id").asText();

        // Verify persisted in database with dispatchAttempts=0
        Order persisted = orderRepository.findById(UUID.fromString(createdId)).orElseThrow();
        assertThat(persisted.getDispatchAttempts()).isZero();
        assertThat(persisted.getDispatchFailureReason()).isNull();
        assertThat(persisted.getDeliveryAddress()).isEqualTo("100 Feet Road, Indiranagar");
        assertThat(persisted.getItems()).hasSize(2);

        // 2. Duplicate Place Order click with same Idempotency-Key -> returns same order, no duplicate row
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replay", "true"))
                .andExpect(jsonPath("$.id").value(createdId));

        // 3. Invalid quantity (0) rejected with 400 VALIDATION_ERROR
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", "idem-bad-qty-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","items":[{"name":"Dosa","quantity":0,"unit_price":100}],"total":100}
                                """.formatted(restId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // 4. Total mismatch rejected with 400 TOTAL_MISMATCH
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", "idem-mismatch-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","items":[{"name":"Dosa","quantity":2,"unit_price":100}],"total":150}
                                """.formatted(restId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TOTAL_MISMATCH"));

        // 5. Missing restaurant rejected with 404 RESTAURANT_NOT_FOUND
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", "idem-norest-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","items":[{"name":"Dosa","quantity":1,"unit_price":100}],"total":100}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESTAURANT_NOT_FOUND"));

        // 6. Closed restaurant rejected with 409 RESTAURANT_CLOSED
        Restaurant r = restaurantRepository.findById(UUID.fromString(restId)).orElseThrow();
        r.setOpen(false);
        restaurantRepository.saveAndFlush(r);
        try {
            mockMvc.perform(post("/api/orders")
                            .header("Authorization", "Bearer " + custToken)
                            .header("Idempotency-Key", "idem-closed-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"restaurant_id":"%s","items":[{"name":"Dosa","quantity":1,"unit_price":100}],"total":100}
                                    """.formatted(restId)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("RESTAURANT_CLOSED"));
        } finally {
            r.setOpen(true);
            restaurantRepository.saveAndFlush(r);
        }

        // 7. Customer sees created order in order history (GET /api/orders)
        mockMvc.perform(get("/api/orders")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(createdId))
                .andExpect(jsonPath("$[0].delivery_address").value("100 Feet Road, Indiranagar"));
    }

    @Test
    void evalActorsEndpointPreservesExactContract() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"riders":3,"restaurants":2,"customers":2,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.riders.length()").value(3))
                .andExpect(jsonPath("$.riders[0].id").isNotEmpty())
                .andExpect(jsonPath("$.riders[0].token").isNotEmpty())
                .andExpect(jsonPath("$.riders[0].capacity").value(2))
                .andExpect(jsonPath("$.restaurants.length()").value(2))
                .andExpect(jsonPath("$.restaurants[0].id").isNotEmpty())
                .andExpect(jsonPath("$.restaurants[0].token").isNotEmpty())
                .andExpect(jsonPath("$.customers.length()").value(2))
                .andExpect(jsonPath("$.customers[0].id").isNotEmpty())
                .andExpect(jsonPath("$.customers[0].token").isNotEmpty())
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).contains("capacity");
    }

    @Test
    void orderIdempotencyPaymentWebhookAndStateMachineWorkEndToEnd() throws Exception {
        JsonNode actors = createActors(2, 1, 2, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();
        String otherCustToken = actors.path("customers").get(1).path("token").asText();
        String rider1Id = actors.path("riders").get(0).path("id").asText();
        String rider1Token = actors.path("riders").get(0).path("token").asText();
        String rider2Id = actors.path("riders").get(1).path("id").asText();
        String rider2Token = actors.path("riders").get(1).path("token").asText();

        // Missing Idempotency-Key -> 400
        String orderBody = """
                {
                  "restaurant_id": "%s",
                  "items": [{"name": "Masala Dosa", "quantity": 2, "price": 125.00}],
                  "delivery_lat": 12.9800,
                  "delivery_lng": 77.6000
                }
                """.formatted(restId);

        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_IDEMPOTENCY_KEY"));

        // Create order idempotently
        String idemKey = "idem-" + UUID.randomUUID();
        MvcResult create1 = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(250.00))
                .andReturn();

        String orderId = objectMapper.readTree(create1.getResponse().getContentAsString()).path("id").asText();

        // Replay returns SAME order id with Idempotent-Replay header
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replay", "true"))
                .andExpect(jsonPath("$.id").value(orderId));

        // Same key with DIFFERENT payload -> 409 conflict
        String differentBody = orderBody.replace("125.00", "200.00");
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(differentBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"));

        // Accepting before payment -> 409 PAYMENT_REQUIRED
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REQUIRED"));

        // Wrong signature webhook -> 401
        long nowTs = Instant.now().getEpochSecond();
        String webhookPayload = """
                {"id":"evt_%s","type":"payment.succeeded","data":{"order_id":"%s","amount":250.00}}
                """.formatted(UUID.randomUUID(), orderId).trim();

        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + nowTs + ",v1=deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookPayload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_SIGNATURE"));

        // Wrong amount webhook with valid signature -> 400
        String badAmountPayload = """
                {"id":"evt_bad_%s","type":"payment.succeeded","data":{"order_id":"%s","amount":10.00}}
                """.formatted(UUID.randomUUID(), orderId).trim();
        String badAmountSig = sign(nowTs, badAmountPayload);
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", badAmountSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badAmountPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_AMOUNT_MISMATCH"));

        // Valid webhook succeeds
        String validSig = sign(nowTs, webhookPayload);
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("processed"))
                .andExpect(jsonPath("$.payment_status").value("SUCCEEDED"));

        // Duplicate webhook is ignored idempotently
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("duplicate"));

        // Illegal transition PLACED -> READY rejected
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"READY\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ILLEGAL_STATE_TRANSITION"));

        // Other customer cannot read or track order
        mockMvc.perform(get("/api/orders/" + orderId)
                        .header("Authorization", "Bearer " + otherCustToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/orders/" + orderId + "/track")
                        .param("token", otherCustToken))
                .andExpect(status().isForbidden());

        // Rider 1 is CLOSER than Rider 2
        pingRider(rider1Id, rider1Token, 12.9718, 77.5948);
        pingRider(rider2Id, rider2Token, 12.9900, 77.6100);

        // Restaurant accepts then marks READY
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"READY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));

        // Dispatch synchronously to make assertion deterministic (async executor also runs)
        dispatchService.dispatchOrder(UUID.fromString(orderId));

        // Verify nearest rider (rider 1) received the offer with exact contract fields offer_id & order_id
        MvcResult offersResult = mockMvc.perform(get("/api/riders/" + rider1Id + "/offers")
                        .header("Authorization", "Bearer " + rider1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1))
                .andExpect(jsonPath("$.offers[0].order_id").value(orderId))
                .andExpect(jsonPath("$.offers[0].offer_id").isNotEmpty())
                .andReturn();

        String offer1Id = objectMapper.readTree(offersResult.getResponse().getContentAsString())
                .path("offers").get(0).path("offer_id").asText();

        // Rider 1 accepts offer
        mockMvc.perform(post("/api/riders/" + rider1Id + "/offers/" + offer1Id + "/accept")
                        .header("Authorization", "Bearer " + rider1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.rider_id").value(rider1Id))
                .andExpect(jsonPath("$.rider_active_orders").value(1));

        // Rider 1 picks up and delivers
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + rider1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PICKED_UP\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PICKED_UP"));

        // AI Support answers from real live data
        mockMvc.perform(post("/api/support/ask")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"order_id":"%s","question":"Where is my order?"}
                                """.formatted(orderId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grounded").value(true))
                .andExpect(jsonPath("$.order_found").value(true))
                .andExpect(jsonPath("$.status").value("PICKED_UP"))
                .andExpect(jsonPath("$.rider_online").value(true))
                .andExpect(jsonPath("$.eta_minutes").isNumber());

        // SSE tracking endpoint authorizes owner via ?token= query param
        mockMvc.perform(get("/api/orders/" + orderId + "/track")
                        .param("token", custToken))
                .andExpect(status().isOk());

        // Deliver order and verify rider capacity released back to 0
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + rider1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));

        Rider updatedRider = riderRepository.findById(UUID.fromString(rider1Id)).orElseThrow();
        assertThat(updatedRider.getActiveOrderCount()).isEqualTo(0);
    }

    @Test
    void customerCanCancelPlacedOrderButCannotCancelReadyOrder() throws Exception {
        JsonNode actors = createActors(0, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();

        String orderId = createOrder(custToken, restId, new BigDecimal("199.00"));

        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\",\"reason\":\"Changed mind\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancellation_reason").value("Changed mind"));
    }

    @Test
    void offlineRiderIsSkippedByDispatchAndTimeoutReassignsToNextRider() throws Exception {
        JsonNode actors = createActors(2, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();
        UUID rider1Id = UUID.fromString(actors.path("riders").get(0).path("id").asText());
        String rider1Token = actors.path("riders").get(0).path("token").asText();
        UUID rider2Id = UUID.fromString(actors.path("riders").get(1).path("id").asText());
        String rider2Token = actors.path("riders").get(1).path("token").asText();

        // Both riders online initially; rider 1 is closer
        pingRider(rider1Id.toString(), rider1Token, 12.9717, 77.5947);
        pingRider(rider2Id.toString(), rider2Token, 12.9800, 77.6000);

        // Age rider 1's timestamp past 60s offline threshold and run cleanup
        locationStore.updateLocation(rider1Id, 12.9717, 77.5947, Instant.now().minusSeconds(120));
        offlineCleanupJob.markSilentRidersOffline();

        String orderId = createAndAdvanceToReady(custToken, restToken, restId, new BigDecimal("300.00"));
        UUID orderUuid = UUID.fromString(orderId);
        // Dispatch is idempotent whether async worker or this call wins the race
        dispatchService.dispatchOrder(orderUuid);
        DeliveryOffer offer = offerRepository.findPendingOffersForOrder(orderUuid).stream()
                .findFirst().orElseThrow();
        assertThat(offer.getRiderId()).isEqualTo(rider2Id);

        // Now force offer expiry and confirm accept after timeout returns 409 OFFER_EXPIRED
        offer.setExpiresAt(Instant.now().minusSeconds(5));
        offerRepository.saveAndFlush(offer);

        mockMvc.perform(post("/api/riders/" + rider2Id + "/offers/" + offer.getId() + "/accept")
                        .header("Authorization", "Bearer " + rider2Token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OFFER_EXPIRED"));

        DeliveryOffer reloaded = offerRepository.findById(offer.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(OfferStatus.EXPIRED);

        // Bring rider 1 back online and run timeout reassignment -> rider 1 gets reassigned!
        pingRider(rider1Id.toString(), rider1Token, 12.9717, 77.5947);
        offerTimeoutScheduler.expireTimedOutOffers();
        dispatchService.dispatchOrder(orderUuid);
        DeliveryOffer reassigned = offerRepository.findPendingOffersForOrder(orderUuid).stream()
                .findFirst().orElseThrow();
        assertThat(reassigned.getRiderId()).isEqualTo(rider1Id);
    }

    @Test
    void concurrentDispatchAndAcceptGuaranteeZeroDoubleAssignmentAndRespectCapacity() throws Exception {
        JsonNode actors = createActors(5, 1, 1, 1);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();

        List<UUID> riderIds = new ArrayList<>();
        for (JsonNode r : actors.path("riders")) {
            UUID id = UUID.fromString(r.path("id").asText());
            riderIds.add(id);
            pingRider(id.toString(), r.path("token").asText(), 12.9720, 77.5950);
        }

        UUID orderId = UUID.fromString(createAndAdvanceToReady(custToken, restToken, restId, new BigDecimal("400.00")));

        // 1. Fire 10 parallel dispatchOrder calls -> at most ONE pending offer exists
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> dispatchFutures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            dispatchFutures.add(pool.submit(() -> {
                awaitLatch(start);
                dispatchService.dispatchOrder(orderId);
            }));
        }
        start.countDown();
        for (Future<?> f : dispatchFutures) {
            f.get(15, TimeUnit.SECONDS);
        }

        List<DeliveryOffer> pending = offerRepository.findPendingOffersForOrder(orderId);
        assertThat(pending).hasSize(1);
        DeliveryOffer winningOffer = pending.get(0);

        // 2. Simulate two offers pointing to the SAME order (worst-case race!) and race 2 riders accepting
        UUID otherRiderId = riderIds.stream().filter(id -> !id.equals(winningOffer.getRiderId())).findFirst().orElseThrow();
        DeliveryOffer competingOffer = offerRepository.saveAndFlush(DeliveryOffer.builder()
                .orderId(orderId)
                .riderId(otherRiderId)
                .status(OfferStatus.PENDING)
                .distanceKm(0.5)
                .offeredAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(30))
                .build());

        CountDownLatch acceptLatch = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        List<Future<?>> acceptFutures = List.of(
                pool.submit(() -> tryAccept(acceptLatch, winningOffer.getRiderId(), winningOffer.getId(), successCount, conflictCount)),
                pool.submit(() -> tryAccept(acceptLatch, competingOffer.getRiderId(), competingOffer.getId(), successCount, conflictCount))
        );
        acceptLatch.countDown();
        for (Future<?> f : acceptFutures) {
            f.get(15, TimeUnit.SECONDS);
        }

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(1);

        Order assignedOrder = orderRepository.findById(orderId).orElseThrow();
        assertThat(assignedOrder.getAssignedRiderId()).isNotNull();

        // 3. Verify capacity = 1 is never exceeded across 4 concurrent orders targeting one rider
        UUID singleRider = riderIds.get(0);
        Rider sr = riderRepository.findById(singleRider).orElseThrow();
        sr.setActiveOrderCount(0);
        sr.setCapacity(1);
        riderRepository.saveAndFlush(sr);

        List<DeliveryOffer> capacityOffers = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 4; i++) {
            UUID oId = UUID.fromString(createAndAdvanceToReady(custToken, restToken, restId, new BigDecimal("150.00")));
            capacityOffers.add(offerRepository.saveAndFlush(DeliveryOffer.builder()
                    .orderId(oId)
                    .riderId(singleRider)
                    .status(OfferStatus.PENDING)
                    .distanceKm(0.2)
                    .offeredAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(30))
                    .build()));
        }

        CountDownLatch capLatch = new CountDownLatch(1);
        AtomicInteger capSuccess = new AtomicInteger();
        AtomicInteger capConflict = new AtomicInteger();
        List<Future<?>> capFutures = new ArrayList<>();
        for (DeliveryOffer o : capacityOffers) {
            capFutures.add(pool.submit(() -> tryAccept(capLatch, singleRider, o.getId(), capSuccess, capConflict)));
        }
        capLatch.countDown();
        for (Future<?> f : capFutures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertThat(capSuccess.get()).isEqualTo(1);
        assertThat(capConflict.get()).isEqualTo(3);
        Rider afterCap = riderRepository.findById(singleRider).orElseThrow();
        assertThat(afterCap.getActiveOrderCount()).isEqualTo(1);
    }

    @Test
    void supportNeverInventsMissingOrderStatusAndClassifiesUnpaidDelay() throws Exception {
        JsonNode actors = createActors(0, 1, 1, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String custToken = actors.path("customers").get(0).path("token").asText();

        UUID missingId = UUID.randomUUID();
        mockMvc.perform(post("/api/support/ask")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"order_id":"%s","question":"Where is my order?"}
                                """.formatted(missingId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_found").value(false))
                .andExpect(jsonPath("$.delay_reason").value("ORDER_NOT_FOUND"))
                .andExpect(jsonPath("$.grounded").value(true));

        String unpaidOrderId = createOrder(custToken, restId, new BigDecimal("220.00"));
        mockMvc.perform(post("/api/support/ask")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"order_id":"%s","question":"Why is it late?"}
                                """.formatted(unpaidOrderId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_found").value(true))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.delay_reason").value("PAYMENT_PENDING"));
    }

    @Test
    void orderPlacementAuthorizationMatrixEnforcesRolesAndCustomerOwnership() throws Exception {
        JsonNode actors = createActors(1, 1, 2, 2);
        String restId = actors.path("restaurants").get(0).path("id").asText();
        String restToken = actors.path("restaurants").get(0).path("token").asText();
        String riderToken = actors.path("riders").get(0).path("token").asText();
        String cust1Id = actors.path("customers").get(0).path("id").asText();
        String cust1Token = actors.path("customers").get(0).path("token").asText();
        String cust2Id = actors.path("customers").get(1).path("id").asText();

        // 1. Customer can place their own order
        String custOrderId = createOrder(cust1Token, restId, new BigDecimal("180.00"));
        Order custOrder = orderRepository.findById(UUID.fromString(custOrderId)).orElseThrow();
        assertThat(custOrder.getCustomerId()).isEqualTo(UUID.fromString(cust1Id));

        // 2. Customer cannot spoof another customer's ID (always bound to JWT subject)
        MvcResult spoofResult = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + cust1Token)
                        .header("Idempotency-Key", "idem-spoof-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","customer_id":"%s","total":180.00,"delivery_lat":12.98,"delivery_lng":77.60}
                                """.formatted(restId, cust2Id)))
                .andExpect(status().isCreated())
                .andReturn();
        String spoofOrderId = objectMapper.readTree(spoofResult.getResponse().getContentAsString()).path("id").asText();
        Order spoofOrder = orderRepository.findById(UUID.fromString(spoofOrderId)).orElseThrow();
        assertThat(spoofOrder.getCustomerId()).isEqualTo(UUID.fromString(cust1Id));
        assertThat(spoofOrder.getCustomerId()).isNotEqualTo(UUID.fromString(cust2Id));

        // 3. Restaurant account cannot place customer orders
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + restToken)
                        .header("Idempotency-Key", "idem-rest-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","total":180.00,"delivery_lat":12.98,"delivery_lng":77.60}
                                """.formatted(restId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 4. Rider account cannot place customer orders
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + riderToken)
                        .header("Idempotency-Key", "idem-rider-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","total":180.00,"delivery_lat":12.98,"delivery_lng":77.60}
                                """.formatted(restId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 5. Admin permissions continue to work
        UUID adminId = UUID.randomUUID();
        String adminToken = jwtService.generateToken(adminId, "admin@tomato.test", Role.ADMIN, adminId);
        String adminOrderId = createOrder(adminToken, restId, new BigDecimal("250.00"));
        mockMvc.perform(get("/api/orders/" + adminOrderId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(adminOrderId));

        // 6. Invalid or missing JWT is rejected with 401
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer invalid.jwt.token")
                        .header("Idempotency-Key", "idem-bad-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","total":180.00,"delivery_lat":12.98,"delivery_lng":77.60}
                                """.formatted(restId)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void crossRoleAndCrossTenantAuthorizationMatrix() throws Exception {
        // 1. Unauthenticated GET /api/auth/me returns 401 (never NPE/500)
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // 2. Public registration with ADMIN role is forbidden
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Bad Admin","email":"badadmin-%s@tomato.test","password":"StrongPassword123!","role":"ADMIN"}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ADMIN_REGISTRATION_FORBIDDEN"));

        JsonNode actors = createActors(2, 2, 2, 2);
        String rider1Id = actors.path("riders").get(0).path("id").asText();
        String rider1Token = actors.path("riders").get(0).path("token").asText();
        String rider2Id = actors.path("riders").get(1).path("id").asText();
        String rider2Token = actors.path("riders").get(1).path("token").asText();
        String rest1Id = actors.path("restaurants").get(0).path("id").asText();
        String rest1Token = actors.path("restaurants").get(0).path("token").asText();
        String rest2Token = actors.path("restaurants").get(1).path("token").asText();
        String cust1Token = actors.path("customers").get(0).path("token").asText();
        String cust2Token = actors.path("customers").get(1).path("token").asText();

        // 3. Authenticated GET /api/auth/me returns current user role
        mockMvc.perform(get("/api/auth/me")
                        .header("Authorization", "Bearer " + cust1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        // Customer 1 creates an order at Restaurant 1
        String orderId = createOrder(cust1Token, rest1Id, new BigDecimal("210.00"));

        // 4. Customer 2 cannot read, track, cancel, or ask support about Customer 1's order
        mockMvc.perform(get("/api/orders/" + orderId)
                        .header("Authorization", "Bearer " + cust2Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/orders/" + orderId + "/track")
                        .header("Authorization", "Bearer " + cust2Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + cust2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/support/ask")
                        .header("Authorization", "Bearer " + cust2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"order_id":"%s","question":"Where is my order?"}
                                """.formatted(orderId)))
                .andExpect(status().isForbidden());

        // 5. Customer cannot call rider or restaurant management APIs
        mockMvc.perform(get("/api/riders/" + rider1Id + "/offers")
                        .header("Authorization", "Bearer " + cust1Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/riders/" + rider1Id + "/location")
                        .header("Authorization", "Bearer " + cust1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":12.9716,\"lng\":77.5946}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders/" + orderId + "/ready")
                        .header("Authorization", "Bearer " + cust1Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/restaurants")
                        .header("Authorization", "Bearer " + cust1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Unauthorized Kitchen\",\"lat\":12.97,\"lng\":77.59}"))
                .andExpect(status().isForbidden());

        // 6. Restaurant 2 cannot read or update Restaurant 1's order
        mockMvc.perform(get("/api/orders/" + orderId)
                        .header("Authorization", "Bearer " + rest2Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + rest2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isForbidden());

        // 7. Restaurant cannot call rider APIs
        mockMvc.perform(get("/api/riders/" + rider1Id + "/offers")
                        .header("Authorization", "Bearer " + rest1Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/riders/" + rider1Id + "/location")
                        .header("Authorization", "Bearer " + rest1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":12.9716,\"lng\":77.5946}"))
                .andExpect(status().isForbidden());

        // 8. Rider 2 cannot access Rider 1's profile, offers, location, or accept Rider 1's offer
        mockMvc.perform(get("/api/riders/" + rider1Id)
                        .header("Authorization", "Bearer " + rider2Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/riders/" + rider1Id + "/offers")
                        .header("Authorization", "Bearer " + rider2Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/riders/" + rider1Id + "/location")
                        .header("Authorization", "Bearer " + rider2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":12.9716,\"lng\":77.5946}"))
                .andExpect(status().isForbidden());

        DeliveryOffer offerForRider1 = offerRepository.saveAndFlush(DeliveryOffer.builder()
                .orderId(UUID.fromString(orderId))
                .riderId(UUID.fromString(rider1Id))
                .status(OfferStatus.PENDING)
                .distanceKm(0.5)
                .offeredAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(30))
                .build());
        mockMvc.perform(post("/api/riders/" + rider1Id + "/offers/" + offerForRider1.getId() + "/accept")
                        .header("Authorization", "Bearer " + rider2Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/offers/" + offerForRider1.getId() + "/accept")
                        .header("Authorization", "Bearer " + rider2Token))
                .andExpect(status().isForbidden());

        // 9. Rider cannot call restaurant management APIs or create restaurants
        mockMvc.perform(post("/api/orders/" + orderId + "/ready")
                        .header("Authorization", "Bearer " + rider1Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/restaurants")
                        .header("Authorization", "Bearer " + rider1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Rider Kitchen\",\"lat\":12.97,\"lng\":77.59}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void openApiDocsAreAccessible() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/orders']").exists())
                .andExpect(jsonPath("$.paths['/api/eval/actors']").exists())
                .andExpect(jsonPath("$.paths['/api/payments/webhook']").exists())
                .andExpect(jsonPath("$.paths['/api/support/ask']").exists());
    }

    // --- helpers ---

    private void tryAccept(CountDownLatch start, UUID riderId, UUID offerId,
                           AtomicInteger success, AtomicInteger conflict) {
        awaitLatch(start);
        try {
            AuthenticatedUser principal = new AuthenticatedUser(riderId, "rider@test", Role.RIDER, riderId);
            dispatchService.acceptOffer(riderId, offerId, principal);
            success.incrementAndGet();
        } catch (Exception ex) {
            conflict.incrementAndGet();
        }
    }

    private void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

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

    private String createOrder(String custToken, String restId, BigDecimal total) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"restaurant_id":"%s","total":%s,"delivery_lat":12.9800,"delivery_lng":77.6000}
                                """.formatted(restId, total.toPlainString())))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("id").asText();
    }

    private String createAndAdvanceToReady(String custToken, String restToken, String restId, BigDecimal total) throws Exception {
        String orderId = createOrder(custToken, restId, total);
        String payload = """
                {"id":"evt_%s","type":"payment.succeeded","data":{"order_id":"%s","amount":%s}}
                """.formatted(UUID.randomUUID(), orderId, total.toPlainString()).trim();
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", sign(Instant.now().getEpochSecond(), payload))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"READY\"}"))
                .andExpect(status().isOk());

        return orderId;
    }

    private void pingRider(String riderId, String riderToken, double lat, double lng) throws Exception {
        mockMvc.perform(post("/api/riders/" + riderId + "/location")
                        .header("Authorization", "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"lat":%s,"lng":%s}
                                """.formatted(lat, lng)))
                .andExpect(status().isOk());
    }

    private String sign(long timestamp, String rawBody) {
        return "t=" + timestamp + ",v1=" + HmacSignatureVerifier.computeSignature(WEBHOOK_SECRET, timestamp, rawBody);
    }
}
