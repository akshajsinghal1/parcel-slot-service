package dev.akshaj.parcelslots;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import dev.akshaj.parcelslots.common.ApiException;
import dev.akshaj.parcelslots.common.ErrorCode;
import dev.akshaj.parcelslots.hold.HoldService;
import dev.akshaj.parcelslots.slot.DeliverySlot;
import dev.akshaj.parcelslots.slot.DeliverySlotRepository;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The core invariant under real concurrency: 50 shoppers race for a window with 10 units of capacity,
 * and exactly 10 get a hold. Each call runs in its own transaction on its own connection, as it would
 * across replicas.
 */
@IntegrationTest
class OverbookingIT {

    private static final int CAPACITY = 10;
    private static final int SHOPPERS = 50;

    @Autowired
    private DeliverySlotRepository slots;

    @Autowired
    private HoldService holds;

    @Test
    void concurrentHoldsNeverExceedCapacity() throws Exception {
        // An evening window the calendar never generates, so this slot belongs to this test alone.
        DeliverySlot slot = slots.save(new DeliverySlot("HUB-WEST-1", LocalDate.of(2030, 1, 20),
                LocalTime.of(19, 0), LocalTime.of(21, 0), CAPACITY));

        CountDownLatch startLine = new CountDownLatch(1);
        List<Future<Boolean>> attempts = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < SHOPPERS; i++) {
                String orderId = "RACE-" + i;
                attempts.add(pool.submit(() -> {
                    startLine.await();
                    try {
                        holds.placeHold(slot.getId(), orderId);
                        return true;
                    } catch (ApiException e) {
                        if (e.code() == ErrorCode.SLOT_FULL) {
                            return false;
                        }
                        throw e;
                    }
                }));
            }
            startLine.countDown();

            int granted = 0;
            for (Future<Boolean> attempt : attempts) {
                if (attempt.get(2, TimeUnit.MINUTES)) {
                    granted++;
                }
            }

            assertThat(granted).isEqualTo(CAPACITY);
            assertThat(slots.findById(slot.getId()).orElseThrow().getReserved()).isEqualTo(CAPACITY);
        }
    }
}
