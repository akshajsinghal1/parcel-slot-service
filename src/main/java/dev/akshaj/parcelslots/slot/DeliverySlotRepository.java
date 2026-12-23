package dev.akshaj.parcelslots.slot;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeliverySlotRepository extends JpaRepository<DeliverySlot, Long> {

    List<DeliverySlot> findByHubIdAndSlotDateOrderByWindowStartAsc(String hubId, LocalDate slotDate);

    boolean existsByHubIdAndSlotDate(String hubId, LocalDate slotDate);

    /**
     * Takes one unit of capacity in a single conditional UPDATE. The database checks and increments
     * atomically, so concurrent requests on any number of replicas can never overbook the slot.
     *
     * @return 1 if a unit was reserved, 0 if the slot was already full
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DeliverySlot s set s.reserved = s.reserved + 1 where s.id = :id and s.reserved < s.capacity")
    int tryReserve(@Param("id") long id);

    /** Gives one unit of capacity back (hold released or expired, booking cancelled). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DeliverySlot s set s.reserved = s.reserved - 1 where s.id = :id and s.reserved > 0")
    int release(@Param("id") long id);
}
