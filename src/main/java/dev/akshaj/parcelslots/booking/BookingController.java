package dev.akshaj.parcelslots.booking;

import java.net.URI;
import java.util.UUID;

import dev.akshaj.parcelslots.idempotency.IdempotencyService;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bookings")
class BookingController {

    private final BookingService bookings;
    private final IdempotencyService idempotency;

    BookingController(BookingService bookings, IdempotencyService idempotency) {
        this.bookings = bookings;
        this.idempotency = idempotency;
    }

    /** Confirms a hold into a booking. Requires an Idempotency-Key, like every POST that creates state. */
    @PostMapping
    ResponseEntity<BookingView> create(
            @RequestHeader(IdempotencyService.HEADER) String idempotencyKey,
            @Valid @RequestBody CreateBookingRequest request) {
        return idempotency.execute(idempotencyKey, "create-booking", request, BookingView.class, () -> {
            BookingView booking = bookings.confirm(request.holdId());
            return ResponseEntity.created(URI.create("/api/v1/bookings/" + booking.bookingId())).body(booking);
        });
    }

    @GetMapping("/{bookingId}")
    BookingView get(@PathVariable UUID bookingId) {
        return bookings.get(bookingId);
    }

    @PostMapping("/{bookingId}/cancel")
    BookingView cancel(@PathVariable UUID bookingId) {
        return bookings.cancel(bookingId);
    }
}
