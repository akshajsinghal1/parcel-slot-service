package dev.akshaj.parcelslots.hold;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SlotHoldRepository extends JpaRepository<SlotHold, UUID> {

    /** Compare-and-set on status. Returns 1 if this caller made the transition, 0 if someone else did. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update SlotHold h set h.status = :to where h.id = :id and h.status = :from")
    int transition(@Param("id") UUID id, @Param("from") HoldStatus from, @Param("to") HoldStatus to);

    /** Confirms a hold only while its TTL has not passed. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update SlotHold h set h.status = :to
            where h.id = :id and h.status = :from and h.expiresAt > :now""")
    int transitionIfUnexpired(@Param("id") UUID id, @Param("from") HoldStatus from, @Param("to") HoldStatus to,
            @Param("now") Instant now);

    /** Expires a hold only once its TTL has passed. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update SlotHold h set h.status = :to
            where h.id = :id and h.status = :from and h.expiresAt <= :now""")
    int transitionIfExpired(@Param("id") UUID id, @Param("from") HoldStatus from, @Param("to") HoldStatus to,
            @Param("now") Instant now);

    /** Oldest-first batch of holds past their TTL; backed by the (status, expires_at) index. */
    @Query("select h from SlotHold h where h.status = :status and h.expiresAt <= :now order by h.expiresAt")
    List<SlotHold> findDue(@Param("status") HoldStatus status, @Param("now") Instant now, Pageable page);
}
