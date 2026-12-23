-- Delivery hubs and their rolling calendar of delivery windows.
CREATE TABLE hub (
    id            VARCHAR(20)  NOT NULL,
    name          VARCHAR(100) NOT NULL,
    time_zone     VARCHAR(40)  NOT NULL,
    slot_capacity INT          NOT NULL,
    CONSTRAINT pk_hub PRIMARY KEY (id),
    CONSTRAINT ck_hub_capacity CHECK (slot_capacity > 0)
);

CREATE TABLE delivery_slot (
    id           BIGINT IDENTITY (1, 1) NOT NULL,
    hub_id       VARCHAR(20) NOT NULL,
    slot_date    DATE        NOT NULL,
    window_start TIME(0)     NOT NULL,
    window_end   TIME(0)     NOT NULL,
    capacity     INT         NOT NULL,
    reserved     INT         NOT NULL CONSTRAINT df_slot_reserved DEFAULT 0,
    CONSTRAINT pk_delivery_slot PRIMARY KEY (id),
    CONSTRAINT fk_slot_hub FOREIGN KEY (hub_id) REFERENCES hub (id),
    CONSTRAINT uq_slot_hub_date_start UNIQUE (hub_id, slot_date, window_start),
    CONSTRAINT ck_slot_window CHECK (window_end > window_start),
    -- Last line of defence against overbooking, even if application code has a bug.
    CONSTRAINT ck_slot_reserved CHECK (reserved >= 0 AND reserved <= capacity)
);

-- Holds use random UUID keys. A clustered index on a random key splits pages on every insert,
-- so the primary key is nonclustered and rows are clustered by creation time instead.
CREATE TABLE slot_hold (
    id         UNIQUEIDENTIFIER  NOT NULL,
    slot_id    BIGINT            NOT NULL,
    order_id   VARCHAR(40)       NOT NULL,
    status     VARCHAR(12)       NOT NULL,
    expires_at DATETIMEOFFSET(3) NOT NULL,
    created_at DATETIMEOFFSET(3) NOT NULL,
    CONSTRAINT pk_slot_hold PRIMARY KEY NONCLUSTERED (id),
    CONSTRAINT fk_hold_slot FOREIGN KEY (slot_id) REFERENCES delivery_slot (id),
    CONSTRAINT ck_hold_status CHECK (status IN ('HELD', 'CONFIRMED', 'RELEASED', 'EXPIRED'))
);
CREATE CLUSTERED INDEX cx_slot_hold_created ON slot_hold (created_at);
-- Serves the expiry reaper: "HELD holds whose TTL has passed, oldest first".
CREATE INDEX ix_slot_hold_status_expires ON slot_hold (status, expires_at);

CREATE TABLE booking (
    id           UNIQUEIDENTIFIER  NOT NULL,
    hold_id      UNIQUEIDENTIFIER  NOT NULL,
    slot_id      BIGINT            NOT NULL,
    order_id     VARCHAR(40)       NOT NULL,
    status       VARCHAR(12)       NOT NULL,
    created_at   DATETIMEOFFSET(3) NOT NULL,
    cancelled_at DATETIMEOFFSET(3) NULL,
    CONSTRAINT pk_booking PRIMARY KEY NONCLUSTERED (id),
    CONSTRAINT uq_booking_hold UNIQUE (hold_id),
    CONSTRAINT fk_booking_hold FOREIGN KEY (hold_id) REFERENCES slot_hold (id),
    CONSTRAINT fk_booking_slot FOREIGN KEY (slot_id) REFERENCES delivery_slot (id),
    CONSTRAINT ck_booking_status CHECK (status IN ('CONFIRMED', 'CANCELLED'))
);
CREATE CLUSTERED INDEX cx_booking_created ON booking (created_at);
-- At most one active booking per order. A filtered unique index (a SQL Server feature) still allows
-- any number of cancelled bookings for the same order.
CREATE UNIQUE INDEX uq_booking_active_order ON booking (order_id) WHERE status = 'CONFIRMED';
