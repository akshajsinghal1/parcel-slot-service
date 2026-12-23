package dev.akshaj.parcelslots.slot;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/hubs")
class SlotController {

    private final SlotQueryService slots;

    SlotController(SlotQueryService slots) {
        this.slots = slots;
    }

    @GetMapping
    List<HubView> hubs() {
        return slots.hubs();
    }

    @GetMapping("/{hubId}/slots")
    List<SlotAvailability> availability(
            @PathVariable String hubId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return slots.availability(hubId, date);
    }
}
