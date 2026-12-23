package dev.akshaj.parcelslots.slot;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import dev.akshaj.parcelslots.config.SlotProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps a rolling calendar of delivery slots: today plus {@code slots.calendar.days-ahead} days for every
 * hub. Runs at startup and nightly. Every replica may run it at once; the unique key on
 * (hub, date, window) turns a duplicate insert into a harmless conflict.
 */
@Service
public class SlotCalendarService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SlotCalendarService.class);

    private final HubRepository hubs;
    private final DeliverySlotRepository slots;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int daysAhead;
    private final List<SlotProperties.Window> windows;

    SlotCalendarService(HubRepository hubs, DeliverySlotRepository slots, TransactionTemplate tx, Clock clock,
            SlotProperties properties) {
        this.hubs = hubs;
        this.slots = slots;
        this.tx = tx;
        this.clock = clock;
        this.daysAhead = properties.calendar().daysAhead();
        this.windows = properties.calendar().parsedWindows();
    }

    @Override
    public void run(ApplicationArguments args) {
        ensureUpcomingSlots();
    }

    @Scheduled(cron = "${slots.calendar.cron:0 15 0 * * *}", zone = "UTC")
    public int ensureUpcomingSlots() {
        int created = 0;
        for (Hub hub : hubs.findAll()) {
            LocalDate today = LocalDate.ofInstant(clock.instant(), hub.zoneId());
            for (int day = 0; day <= daysAhead; day++) {
                created += createDayIfMissing(hub, today.plusDays(day));
            }
        }
        if (created > 0) {
            log.info("Created {} delivery slots", created);
        }
        return created;
    }

    private int createDayIfMissing(Hub hub, LocalDate date) {
        try {
            Integer created = tx.execute(status -> {
                if (slots.existsByHubIdAndSlotDate(hub.getId(), date)) {
                    return 0;
                }
                List<DeliverySlot> day = windows.stream()
                        .map(w -> new DeliverySlot(hub.getId(), date, w.start(), w.end(), hub.getSlotCapacity()))
                        .toList();
                slots.saveAll(day);
                return day.size();
            });
            return created == null ? 0 : created;
        } catch (DataIntegrityViolationException raced) {
            log.debug("Slots for {} on {} were created by another replica", hub.getId(), date);
            return 0;
        }
    }
}
