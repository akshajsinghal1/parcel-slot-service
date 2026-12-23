package dev.akshaj.parcelslots.hold;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import dev.akshaj.parcelslots.common.ApiException;
import dev.akshaj.parcelslots.common.ErrorCode;
import dev.akshaj.parcelslots.config.SlotProperties;
import dev.akshaj.parcelslots.idempotency.IdempotencyService;
import dev.akshaj.parcelslots.idempotency.IdempotencyStore;
import dev.akshaj.parcelslots.idempotency.InMemoryIdempotencyStore;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP contract of the holds API: status codes, headers, idempotency and error bodies. */
@WebMvcTest(HoldController.class)
@Import({IdempotencyService.class, HoldControllerTest.Config.class})
class HoldControllerTest {

    private static final String VALID_BODY = """
            {"slotId": 42, "orderId": "ORDER-1"}""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private HoldService holds;

    @Test
    void placesAHoldAndPointsToIt() throws Exception {
        UUID holdId = stubHold();

        placeHold(newKey(), VALID_BODY)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/holds/" + holdId))
                .andExpect(jsonPath("$.holdId").value(holdId.toString()))
                .andExpect(jsonPath("$.status").value("HELD"));
    }

    @Test
    void replaysARetryInsteadOfPlacingASecondHold() throws Exception {
        UUID holdId = stubHold();
        String key = newKey();

        placeHold(key, VALID_BODY).andExpect(status().isCreated());
        placeHold(key, VALID_BODY)
                .andExpect(status().isCreated())
                .andExpect(header().string(IdempotencyService.REPLAYED_HEADER, "true"))
                .andExpect(header().string("Location", "/api/v1/holds/" + holdId))
                .andExpect(jsonPath("$.holdId").value(holdId.toString()));

        verify(holds, times(1)).placeHold(42L, "ORDER-1");
    }

    @Test
    void rejectsAKeyReusedWithADifferentBody() throws Exception {
        stubHold();
        String key = newKey();

        placeHold(key, VALID_BODY).andExpect(status().isCreated());
        placeHold(key, """
                {"slotId": 43, "orderId": "ORDER-1"}""")
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void requiresAnIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v1/holds").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(holds);
    }

    @Test
    void reportsEachInvalidField() throws Exception {
        placeHold(newKey(), """
                {"slotId": -1, "orderId": ""}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.slotId").exists())
                .andExpect(jsonPath("$.errors.orderId").exists());

        verifyNoInteractions(holds);
    }

    @Test
    void mapsAFullSlotToAConflictProblem() throws Exception {
        when(holds.placeHold(42L, "ORDER-1"))
                .thenThrow(new ApiException(ErrorCode.SLOT_FULL, "Slot 42 has no capacity left"));

        placeHold(newKey(), VALID_BODY)
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SLOT_FULL"))
                .andExpect(jsonPath("$.detail").value("Slot 42 has no capacity left"));
    }

    private UUID stubHold() {
        UUID holdId = UUID.randomUUID();
        when(holds.placeHold(42L, "ORDER-1")).thenReturn(
                new HoldView(holdId, 42L, "ORDER-1", HoldStatus.HELD, Instant.parse("2030-01-15T12:10:00Z")));
        return holdId;
    }

    private ResultActions placeHold(String idempotencyKey, String body) throws Exception {
        return mvc.perform(post("/api/v1/holds")
                .header(IdempotencyService.HEADER, idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Keys are unique per test because the in-memory store lives as long as the cached context. */
    private static String newKey() {
        return "test-" + UUID.randomUUID();
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SlotProperties.class)
    static class Config {

        @Bean
        IdempotencyStore idempotencyStore() {
            return new InMemoryIdempotencyStore(Clock.systemUTC());
        }

        @Bean
        @Primary
        MeterRegistry testMeterRegistry() {
            return new SimpleMeterRegistry();
        }
    }
}
