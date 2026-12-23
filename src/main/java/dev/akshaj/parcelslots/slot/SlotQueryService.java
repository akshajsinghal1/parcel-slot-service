package dev.akshaj.parcelslots.slot;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import dev.akshaj.parcelslots.common.ApiException;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SlotQueryService {

    private final HubRepository hubs;
    private final DeliverySlotRepository slots;
    private final AvailabilityCache cache;

    SlotQueryService(HubRepository hubs, DeliverySlotRepository slots, AvailabilityCache cache) {
        this.hubs = hubs;
        this.slots = slots;
        this.cache = cache;
    }

    @Transactional(readOnly = true)
    public List<HubView> hubs() {
        return hubs.findAll(Sort.by("id")).stream().map(HubView::from).toList();
    }

    /**
     * Cache-aside read of one hub's windows for a day. The cached numbers are advisory: a slot shown
     * as available can still be full by the time the shopper clicks, and placing the hold is where
     * capacity is actually enforced.
     */
    @Transactional(readOnly = true)
    public List<SlotAvailability> availability(String hubId, LocalDate date) {
        Optional<List<SlotAvailability>> cached = cache.get(hubId, date);
        if (cached.isPresent()) {
            return cached.get();
        }
        if (!hubs.existsById(hubId)) {
            throw ApiException.notFound("Hub", hubId);
        }
        List<SlotAvailability> fresh = slots.findByHubIdAndSlotDateOrderByWindowStartAsc(hubId, date).stream()
                .map(SlotAvailability::from)
                .toList();
        cache.put(hubId, date, fresh);
        return fresh;
    }
}
