package dev.akshaj.parcelslots.hold;

import java.time.Clock;
import java.util.List;

import dev.akshaj.parcelslots.config.SlotProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Returns capacity from holds whose TTL passed. Runs on every replica without a distributed lock:
 * each expiry is a conditional UPDATE, so two replicas racing on the same hold cannot both release it.
 */
@Component
public class HoldExpiryReaper {

    private static final Logger log = LoggerFactory.getLogger(HoldExpiryReaper.class);

    private final SlotHoldRepository holds;
    private final HoldService holdService;
    private final Clock clock;
    private final int batchSize;

    HoldExpiryReaper(SlotHoldRepository holds, HoldService holdService, Clock clock, SlotProperties properties) {
        this.holds = holds;
        this.holdService = holdService;
        this.clock = clock;
        this.batchSize = properties.reaper().batchSize();
    }

    /** @return how many holds this run expired */
    @Scheduled(fixedDelayString = "${slots.reaper.interval:PT30S}", initialDelayString = "${slots.reaper.interval:PT30S}")
    public int expireDueHolds() {
        List<SlotHold> due = holds.findDue(HoldStatus.HELD, clock.instant(), PageRequest.of(0, batchSize));
        int expired = 0;
        for (SlotHold hold : due) {
            try {
                // Each expiry commits on its own, so one bad row cannot roll back the whole batch.
                if (holdService.expire(hold.getId(), hold.getSlotId())) {
                    expired++;
                }
            } catch (RuntimeException e) {
                log.warn("Could not expire hold {}", hold.getId(), e);
            }
        }
        if (expired > 0) {
            log.info("Expired {} holds", expired);
        }
        return expired;
    }
}
