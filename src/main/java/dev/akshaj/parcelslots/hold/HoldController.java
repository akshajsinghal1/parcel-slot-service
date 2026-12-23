package dev.akshaj.parcelslots.hold;

import java.net.URI;
import java.util.UUID;

import dev.akshaj.parcelslots.idempotency.IdempotencyService;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/holds")
class HoldController {

    private final HoldService holds;
    private final IdempotencyService idempotency;

    HoldController(HoldService holds, IdempotencyService idempotency) {
        this.holds = holds;
        this.idempotency = idempotency;
    }

    /** Clients retry on timeouts, so creating a hold requires an Idempotency-Key. */
    @PostMapping
    ResponseEntity<HoldView> place(
            @RequestHeader(IdempotencyService.HEADER) String idempotencyKey,
            @Valid @RequestBody PlaceHoldRequest request) {
        return idempotency.execute(idempotencyKey, "place-hold", request, HoldView.class, () -> {
            HoldView hold = holds.placeHold(request.slotId(), request.orderId());
            return ResponseEntity.created(URI.create("/api/v1/holds/" + hold.holdId())).body(hold);
        });
    }

    @GetMapping("/{holdId}")
    HoldView get(@PathVariable UUID holdId) {
        return holds.get(holdId);
    }

    @DeleteMapping("/{holdId}")
    ResponseEntity<Void> release(@PathVariable UUID holdId) {
        holds.release(holdId);
        return ResponseEntity.noContent().build();
    }
}
