package dev.akshaj.parcelslots.booking;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    /** Compare-and-set on status; returns 1 only for the caller that actually cancelled. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Booking b set b.status = :to, b.cancelledAt = :at
            where b.id = :id and b.status = :from""")
    int transition(@Param("id") UUID id, @Param("from") BookingStatus from, @Param("to") BookingStatus to,
            @Param("at") Instant at);
}
