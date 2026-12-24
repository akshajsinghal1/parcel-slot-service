-- Every reserved unit must belong to exactly one active hold or booking. Fails if a slot is overbooked or its
-- count is off. Run it when no traffic is flowing.
SET NOCOUNT ON;
SELECT s.id, s.capacity, s.reserved, SUM(CASE WHEN a.slot_id IS NULL THEN 0 ELSE 1 END) AS active
INTO #slots
FROM delivery_slot s
LEFT JOIN (
    SELECT h.slot_id
    FROM slot_hold h
    LEFT JOIN booking b ON b.hold_id = h.id
    WHERE h.status = 'HELD' OR b.status = 'CONFIRMED'
) a ON a.slot_id = s.id
GROUP BY s.id, s.capacity, s.reserved;

SELECT COUNT(*) AS slots,
       SUM(reserved) AS reserved_units,
       SUM(CASE WHEN reserved = capacity THEN 1 ELSE 0 END) AS full_slots,
       SUM(CASE WHEN reserved > capacity THEN 1 ELSE 0 END) AS overbooked_slots,
       SUM(CASE WHEN reserved <> active THEN 1 ELSE 0 END) AS miscounted_slots
FROM #slots;
SELECT 'holds' AS what, status, COUNT(*) AS n FROM slot_hold GROUP BY status
UNION ALL
SELECT 'bookings', status, COUNT(*) FROM booking GROUP BY status;

IF EXISTS (SELECT 1 FROM #slots WHERE reserved > capacity OR reserved <> active)
    THROW 50001, 'Some slots are overbooked or miscounted', 1;
