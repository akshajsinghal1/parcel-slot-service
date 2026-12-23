package dev.akshaj.parcelslots;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import dev.akshaj.parcelslots.hold.HoldExpiryReaper;
import dev.akshaj.parcelslots.idempotency.IdempotencyService;
import dev.akshaj.parcelslots.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end through HTTP, SQL Server, Redis and Aerospike. Each test uses its own delivery window, so
 * holds left behind by one test never change the numbers another test checks.
 */
@IntegrationTest
class BookingFlowIT {

    private static final LocalDate DELIVERY_DATE = LocalDate.of(2030, 1, 16);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private HoldExpiryReaper reaper;

    @BeforeEach
    void resetClock() {
        clock.set(TestClockConfiguration.START);
    }

    @Test
    void holdConfirmAndCancelKeepCapacityInStep() throws Exception {
        long slotId = slotAt("HUB-EAST-1", 0);
        int before = remaining("HUB-EAST-1", slotId);

        String holdId = holdIdOf(placeHold(slotId, newOrder(), newKey()).andExpect(status().isCreated()));
        assertThat(remaining("HUB-EAST-1", slotId)).as("hold takes one unit").isEqualTo(before - 1);

        String bookingId = JsonPath.read(body(confirm(holdId, newKey()).andExpect(status().isCreated())), "$.bookingId");
        assertThat(remaining("HUB-EAST-1", slotId)).as("confirming keeps the unit").isEqualTo(before - 1);

        mvc.perform(post("/api/v1/bookings/{id}/cancel", bookingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(remaining("HUB-EAST-1", slotId)).as("cancelling returns the unit").isEqualTo(before);
    }

    @Test
    void aRetriedRequestReturnsTheSameHoldAndReservesOnce() throws Exception {
        long slotId = slotAt("HUB-EAST-1", 1);
        int before = remaining("HUB-EAST-1", slotId);
        String key = newKey();
        String order = newOrder();

        String first = holdIdOf(placeHold(slotId, order, key).andExpect(status().isCreated()));
        String retry = holdIdOf(placeHold(slotId, order, key)
                .andExpect(status().isCreated())
                .andExpect(header().string(IdempotencyService.REPLAYED_HEADER, "true")));

        assertThat(retry).isEqualTo(first);
        assertThat(remaining("HUB-EAST-1", slotId)).isEqualTo(before - 1);
    }

    @Test
    void expiredHoldsGiveCapacityBackAndCannotBeConfirmed() throws Exception {
        long slotId = slotAt("HUB-EAST-1", 2);
        int before = remaining("HUB-EAST-1", slotId);
        String holdId = holdIdOf(placeHold(slotId, newOrder(), newKey()).andExpect(status().isCreated()));

        clock.advance(Duration.ofMinutes(11));
        assertThat(reaper.expireDueHolds()).isPositive();

        confirm(holdId, newKey())
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("HOLD_EXPIRED"));
        assertThat(remaining("HUB-EAST-1", slotId)).isEqualTo(before);
    }

    @Test
    void anOrderCannotBeBookedTwice() throws Exception {
        String order = newOrder();
        String firstHold = holdIdOf(placeHold(slotAt("HUB-CENTRAL-1", 0), order, newKey()));
        String secondHold = holdIdOf(placeHold(slotAt("HUB-CENTRAL-1", 1), order, newKey()));

        confirm(firstHold, newKey()).andExpect(status().isCreated());
        confirm(secondHold, newKey())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_ALREADY_BOOKED"));

        mvc.perform(get("/api/v1/holds/{id}", secondHold))
                .andExpect(jsonPath("$.status").value("HELD"));
    }

    // --- helpers ---------------------------------------------------------------------------------

    private ResultActions placeHold(long slotId, String orderId, String idempotencyKey) throws Exception {
        return mvc.perform(post("/api/v1/holds")
                .header(IdempotencyService.HEADER, idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slotId\": %d, \"orderId\": \"%s\"}".formatted(slotId, orderId)));
    }

    private ResultActions confirm(String holdId, String idempotencyKey) throws Exception {
        return mvc.perform(post("/api/v1/bookings")
                .header(IdempotencyService.HEADER, idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"holdId\": \"%s\"}".formatted(holdId)));
    }

    private long slotAt(String hubId, int windowIndex) throws Exception {
        Number slotId = JsonPath.read(availability(hubId), "$[" + windowIndex + "].slotId");
        return slotId.longValue();
    }

    private int remaining(String hubId, long slotId) throws Exception {
        List<Integer> remaining = JsonPath.read(availability(hubId), "$[?(@.slotId == " + slotId + ")].remaining");
        return remaining.getFirst();
    }

    private String availability(String hubId) throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/hubs/{hub}/slots", hubId).param("date", DELIVERY_DATE.toString()))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString();
    }

    private static String holdIdOf(ResultActions response) throws Exception {
        return JsonPath.read(body(response), "$.holdId");
    }

    private static String body(ResultActions response) throws Exception {
        return response.andReturn().getResponse().getContentAsString();
    }

    private static String newKey() {
        return "it-" + UUID.randomUUID();
    }

    private static String newOrder() {
        return "ORDER-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
