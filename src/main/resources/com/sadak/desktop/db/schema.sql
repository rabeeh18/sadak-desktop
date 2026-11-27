-- Sadak desktop schema for MySQL 8.
-- Same model as the web edition's PostgreSQL schema (migrations V1 to V8), translated:
--   * bigserial            -> BIGINT AUTO_INCREMENT
--   * timestamptz          -> DATETIME(3), always written and read as UTC by the DAO layer
--   * partial unique index -> a STORED generated column that is NULL when the rule does not apply,
--                             plus a UNIQUE index on it (MySQL allows many NULLs in a unique index)
--   * sequences            -> the code_sequences table, advanced with LAST_INSERT_ID(expr)

CREATE TABLE warehouses (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    code         VARCHAR(12)  NOT NULL UNIQUE,
    name         VARCHAR(120) NOT NULL,
    city         VARCHAR(80)  NOT NULL,
    address      VARCHAR(255) NOT NULL,
    lat          DOUBLE NOT NULL,
    lng          DOUBLE NOT NULL,
    active       BOOLEAN NOT NULL DEFAULT TRUE,
    desk_phone   VARCHAR(20),
    desk_opens   TIME,
    desk_closes  TIME,
    created_at   DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3))
);

CREATE TABLE users (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    username      VARCHAR(60)  NOT NULL UNIQUE,
    email         VARCHAR(254) NOT NULL UNIQUE,
    full_name     VARCHAR(120) NOT NULL,
    role          VARCHAR(20)  NOT NULL CHECK (role IN ('DISPATCHER', 'DRIVER', 'WAREHOUSE')),
    warehouse_id  BIGINT,
    enabled       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at    DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    CONSTRAINT fk_users_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouses (id)
);

CREATE TABLE vehicles (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    registration       VARCHAR(20) NOT NULL UNIQUE,
    type               VARCHAR(30) NOT NULL,
    capacity_kg        INT NOT NULL CHECK (capacity_kg > 0),
    home_warehouse_id  BIGINT NOT NULL,
    status             VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE'
        CHECK (status IN ('AVAILABLE', 'ON_TRIP', 'BROKEN_DOWN', 'MAINTENANCE', 'RETIRED')),
    last_lat           DOUBLE,
    last_lng           DOUBLE,
    last_seen_at       DATETIME(3),
    simulated          BOOLEAN NOT NULL DEFAULT TRUE,
    created_at         DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    CONSTRAINT fk_vehicles_warehouse FOREIGN KEY (home_warehouse_id) REFERENCES warehouses (id)
);

CREATE TABLE drivers (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id           BIGINT UNIQUE,
    full_name         VARCHAR(120) NOT NULL,
    phone             VARCHAR(20)  NOT NULL,
    license_number    VARCHAR(30)  NOT NULL UNIQUE,
    license_expiry    DATE         NOT NULL,
    home_warehouse_id BIGINT       NOT NULL,
    status            VARCHAR(20)  NOT NULL DEFAULT 'AVAILABLE'
        CHECK (status IN ('AVAILABLE', 'ON_TRIP', 'OFF_DUTY', 'UNAVAILABLE')),
    created_at        DATETIME(3)  NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    CONSTRAINT fk_drivers_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_drivers_warehouse FOREIGN KEY (home_warehouse_id) REFERENCES warehouses (id)
);

CREATE TABLE maintenance_records (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    vehicle_id  BIGINT       NOT NULL,
    kind        VARCHAR(20)  NOT NULL CHECK (kind IN ('BREAKDOWN', 'SCHEDULED')),
    reason      VARCHAR(255) NOT NULL,
    started_at  DATETIME(3)  NOT NULL,
    ended_at    DATETIME(3),
    created_by  VARCHAR(60),
    -- one open record per vehicle (Postgres: partial unique index where ended_at is null)
    open_vehicle BIGINT AS (CASE WHEN ended_at IS NULL THEN vehicle_id END) STORED,
    CONSTRAINT ck_maintenance_dates CHECK (ended_at IS NULL OR ended_at >= started_at),
    CONSTRAINT fk_maintenance_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    UNIQUE KEY ux_maintenance_open (open_vehicle),
    KEY ix_maintenance_vehicle (vehicle_id, started_at)
);

CREATE TABLE trips (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    code                VARCHAR(20) NOT NULL UNIQUE,
    warehouse_id        BIGINT      NOT NULL,
    vehicle_id          BIGINT      NOT NULL,
    driver_id           BIGINT      NOT NULL,
    status              VARCHAR(20) NOT NULL DEFAULT 'PLANNED'
        CHECK (status IN ('PLANNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')),
    planned_start       DATETIME(3) NOT NULL,
    planned_end         DATETIME(3),
    actual_start        DATETIME(3),
    actual_end          DATETIME(3),
    total_weight_kg     INT NOT NULL DEFAULT 0,
    delay_adjust_min    INT NOT NULL DEFAULT 0,
    auto_complete_stops BOOLEAN NOT NULL DEFAULT TRUE,
    risk_score          INT NOT NULL DEFAULT 0,
    risk_band           VARCHAR(10) NOT NULL DEFAULT 'LOW' CHECK (risk_band IN ('LOW', 'MEDIUM', 'HIGH')),
    risk_reasons        TEXT,
    risk_evaluated_at   DATETIME(3),
    created_by          VARCHAR(60),
    created_at          DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    version             INT NOT NULL DEFAULT 0,
    -- a vehicle and a driver can be on at most one live trip at a time
    live_vehicle BIGINT AS (CASE WHEN status IN ('PLANNED', 'IN_PROGRESS') THEN vehicle_id END) STORED,
    live_driver  BIGINT AS (CASE WHEN status IN ('PLANNED', 'IN_PROGRESS') THEN driver_id END) STORED,
    CONSTRAINT fk_trips_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouses (id),
    CONSTRAINT fk_trips_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT fk_trips_driver FOREIGN KEY (driver_id) REFERENCES drivers (id),
    UNIQUE KEY ux_trips_live_vehicle (live_vehicle),
    UNIQUE KEY ux_trips_live_driver (live_driver),
    KEY ix_trips_status (status),
    KEY ix_trips_planned_start (planned_start)
);

CREATE TABLE route_versions (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id          BIGINT      NOT NULL,
    version_no       INT         NOT NULL,
    active           BOOLEAN     NOT NULL DEFAULT TRUE,
    geometry         MEDIUMTEXT  NOT NULL,
    distance_m       INT         NOT NULL,
    duration_s       INT         NOT NULL,
    leg_distances_m  TEXT        NOT NULL,
    leg_durations_s  TEXT        NOT NULL,
    start_offset_m   INT         NOT NULL DEFAULT 0,
    estimated        BOOLEAN     NOT NULL DEFAULT FALSE,
    reason           VARCHAR(255) NOT NULL,
    created_by       VARCHAR(60),
    created_at       DATETIME(3) NOT NULL,
    active_trip BIGINT AS (CASE WHEN active THEN trip_id END) STORED,
    -- no ON DELETE CASCADE: MySQL forbids it on the base column of a stored generated column
    CONSTRAINT fk_routes_trip FOREIGN KEY (trip_id) REFERENCES trips (id),
    UNIQUE KEY ux_route_version (trip_id, version_no),
    UNIQUE KEY ux_route_active (active_trip)
);

CREATE TABLE trip_stops (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id            BIGINT      NOT NULL,
    seq                INT         NOT NULL,
    kind               VARCHAR(12) NOT NULL DEFAULT 'DELIVERY' CHECK (kind IN ('DELIVERY', 'TRANSFER')),
    name               VARCHAR(160) NOT NULL,
    address            VARCHAR(255) NOT NULL,
    lat                DOUBLE NOT NULL,
    lng                DOUBLE NOT NULL,
    service_min        INT NOT NULL DEFAULT 10,
    planned_arrival    DATETIME(3),
    eta                DATETIME(3),
    actual_arrival     DATETIME(3),
    actual_departure   DATETIME(3),
    status             VARCHAR(12) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'ARRIVED', 'COMPLETED', 'FAILED', 'SKIPPED')),
    route_version_no   INT NOT NULL DEFAULT 1,
    leg_index          INT NOT NULL DEFAULT 0,
    CONSTRAINT fk_stops_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    UNIQUE KEY ux_stop_seq (trip_id, seq)
);

CREATE TABLE trip_assignments (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id     BIGINT       NOT NULL,
    vehicle_id  BIGINT       NOT NULL,
    driver_id   BIGINT       NOT NULL,
    reason      VARCHAR(255) NOT NULL,
    assigned_by VARCHAR(60),
    assigned_at DATETIME(3)  NOT NULL,
    CONSTRAINT fk_assign_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_assign_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT fk_assign_driver FOREIGN KEY (driver_id) REFERENCES drivers (id),
    KEY ix_assignments_trip (trip_id)
);

CREATE TABLE shipments (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    tracking_no         VARCHAR(20)  NOT NULL UNIQUE,
    origin_warehouse_id BIGINT       NOT NULL,
    recipient_name      VARCHAR(120) NOT NULL,
    recipient_phone     VARCHAR(20),
    dest_name           VARCHAR(160) NOT NULL,
    dest_address        VARCHAR(255) NOT NULL,
    dest_pin            VARCHAR(6)   NOT NULL,
    dest_lat            DOUBLE NOT NULL,
    dest_lng            DOUBLE NOT NULL,
    weight_kg           INT NOT NULL CHECK (weight_kg > 0),
    deadline            DATETIME(3) NOT NULL,
    status              VARCHAR(20) NOT NULL DEFAULT 'CREATED'
        CHECK (status IN ('CREATED', 'PLANNED', 'OUT_FOR_DELIVERY', 'DELIVERED', 'FAILED', 'CANCELLED')),
    trip_id             BIGINT,
    stop_id             BIGINT,
    delivered_at        DATETIME(3),
    failure_reason      VARCHAR(255),
    attempts            INT NOT NULL DEFAULT 0,
    was_delayed         BOOLEAN NOT NULL DEFAULT FALSE,
    customer_note       VARCHAR(200),
    customer_note_at    DATETIME(3),
    created_at          DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    CONSTRAINT fk_shipments_origin FOREIGN KEY (origin_warehouse_id) REFERENCES warehouses (id),
    CONSTRAINT fk_shipments_trip FOREIGN KEY (trip_id) REFERENCES trips (id),
    CONSTRAINT fk_shipments_stop FOREIGN KEY (stop_id) REFERENCES trip_stops (id),
    KEY ix_shipments_status (status),
    KEY ix_shipments_deadline (deadline)
);

CREATE TABLE delivery_proofs (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    stop_id         BIGINT       NOT NULL,
    recipient_name  VARCHAR(120) NOT NULL,
    note            VARCHAR(500),
    lat             DOUBLE,
    lng             DOUBLE,
    captured_by     VARCHAR(60),
    captured_at     DATETIME(3)  NOT NULL,
    CONSTRAINT fk_proofs_stop FOREIGN KEY (stop_id) REFERENCES trip_stops (id) ON DELETE CASCADE
);

CREATE TABLE vehicle_locations (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    vehicle_id   BIGINT      NOT NULL,
    trip_id      BIGINT,
    recorded_at  DATETIME(3) NOT NULL,
    lat          DOUBLE NOT NULL,
    lng          DOUBLE NOT NULL,
    speed_kph    FLOAT,
    CONSTRAINT fk_locations_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT fk_locations_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE SET NULL,
    KEY ix_locations_vehicle_time (vehicle_id, recorded_at),
    KEY ix_locations_trip_time (trip_id, recorded_at)
);

CREATE TABLE status_history (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    entity_type  VARCHAR(20) NOT NULL,
    entity_id    BIGINT      NOT NULL,
    from_status  VARCHAR(20),
    to_status    VARCHAR(20) NOT NULL,
    reason       VARCHAR(255),
    actor        VARCHAR(60),
    changed_at   DATETIME(3) NOT NULL,
    KEY ix_status_history_entity (entity_type, entity_id, changed_at)
);

CREATE TABLE risk_rules (
    code         VARCHAR(30) PRIMARY KEY,
    label        VARCHAR(120) NOT NULL,
    description  VARCHAR(400) NOT NULL,
    points       INT NOT NULL CHECK (points >= 0),
    threshold    DOUBLE,
    unit         VARCHAR(20),
    enabled      BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order   INT NOT NULL DEFAULT 0,
    updated_at   DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    updated_by   VARCHAR(60)
);

CREATE TABLE system_settings (
    setting_key  VARCHAR(60) PRIMARY KEY,
    value        VARCHAR(255) NOT NULL,
    label        VARCHAR(120) NOT NULL,
    description  VARCHAR(400) NOT NULL,
    updated_at   DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    updated_by   VARCHAR(60)
);

CREATE TABLE risk_evaluations (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id       BIGINT      NOT NULL,
    evaluated_at  DATETIME(3) NOT NULL,
    score         INT         NOT NULL,
    band          VARCHAR(10) NOT NULL,
    reasons       TEXT        NOT NULL,
    CONSTRAINT fk_risk_eval_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    KEY ix_risk_eval_trip (trip_id, evaluated_at)
);

CREATE TABLE sla_breach_events (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    shipment_id   BIGINT      NOT NULL,
    trip_id       BIGINT,
    deadline      DATETIME(3) NOT NULL,
    breached_at   DATETIME(3) NOT NULL,
    minutes_late  INT         NOT NULL,
    kind          VARCHAR(20) NOT NULL CHECK (kind IN ('LATE_DELIVERY', 'FAILED', 'DEADLINE_PASSED')),
    CONSTRAINT fk_breach_shipment FOREIGN KEY (shipment_id) REFERENCES shipments (id),
    CONSTRAINT fk_breach_trip FOREIGN KEY (trip_id) REFERENCES trips (id),
    UNIQUE KEY ux_breach_kind (shipment_id, kind)
);

CREATE TABLE incidents (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    code              VARCHAR(20) NOT NULL UNIQUE,
    type              VARCHAR(30) NOT NULL
        CHECK (type IN ('SLA_RISK', 'BREAKDOWN', 'LONG_STOP', 'ROUTE_DEVIATION', 'LOCATION_STALE', 'NOT_DEPARTED')),
    severity          VARCHAR(10) NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH')),
    status            VARCHAR(20) NOT NULL DEFAULT 'DETECTED' CHECK (status IN ('DETECTED', 'IN_PROGRESS', 'RESOLVED')),
    trip_id           BIGINT,
    shipment_id       BIGINT,
    vehicle_id        BIGINT,
    title             VARCHAR(200) NOT NULL,
    details           TEXT,
    detected_at       DATETIME(3) NOT NULL,
    last_detected_at  DATETIME(3) NOT NULL,
    detection_count   INT NOT NULL DEFAULT 1,
    acknowledged_at   DATETIME(3),
    owner_username    VARCHAR(60),
    escalated         BOOLEAN NOT NULL DEFAULT FALSE,
    resolved_at       DATETIME(3),
    resolution        VARCHAR(500),
    condition_cleared BOOLEAN NOT NULL DEFAULT FALSE,
    version           INT NOT NULL DEFAULT 0,
    -- one open incident per trip and type (Postgres: ux_incident_open ... where status <> 'RESOLVED')
    open_key VARCHAR(60) AS (CASE WHEN status <> 'RESOLVED' THEN CONCAT(trip_id, ':', type) END) STORED,
    CONSTRAINT fk_incidents_trip FOREIGN KEY (trip_id) REFERENCES trips (id),
    CONSTRAINT fk_incidents_shipment FOREIGN KEY (shipment_id) REFERENCES shipments (id),
    CONSTRAINT fk_incidents_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    UNIQUE KEY ux_incident_open (open_key),
    KEY ix_incidents_status (status, detected_at)
);

CREATE TABLE incident_actions (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    incident_id   BIGINT       NOT NULL,
    action        VARCHAR(30)  NOT NULL,
    note          VARCHAR(1000),
    actor         VARCHAR(60)  NOT NULL,
    performed_at  DATETIME(3)  NOT NULL,
    CONSTRAINT fk_actions_incident FOREIGN KEY (incident_id) REFERENCES incidents (id) ON DELETE CASCADE,
    KEY ix_incident_actions (incident_id, performed_at)
);

CREATE TABLE notifications (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id      BIGINT       NOT NULL,
    severity     VARCHAR(10)  NOT NULL,
    title        VARCHAR(200) NOT NULL,
    body         VARCHAR(500),
    link         VARCHAR(200),
    created_at   DATETIME(3)  NOT NULL,
    read_at      DATETIME(3),
    CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    KEY ix_notifications_user (user_id, read_at, created_at)
);

CREATE TABLE audit_log (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor        VARCHAR(60)  NOT NULL,
    action       VARCHAR(60)  NOT NULL,
    entity_type  VARCHAR(30)  NOT NULL,
    entity_id    VARCHAR(40),
    summary      VARCHAR(300) NOT NULL,
    occurred_at  DATETIME(3)  NOT NULL,
    KEY ix_audit_time (occurred_at),
    KEY ix_audit_entity (entity_type, entity_id)
);

CREATE TABLE complaints (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    code              VARCHAR(20)  NOT NULL UNIQUE,
    shipment_id       BIGINT       NOT NULL,
    warehouse_id      BIGINT       NOT NULL,
    category          VARCHAR(20)  NOT NULL
        CHECK (category IN ('LATE', 'NOT_RECEIVED', 'DAMAGED', 'WRONG_ADDRESS', 'DRIVER', 'OTHER')),
    message           VARCHAR(500) NOT NULL,
    callback_phone    VARCHAR(20)  NOT NULL,
    status            VARCHAR(20)  NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'IN_PROGRESS', 'RESOLVED')),
    created_at        DATETIME(3)  NOT NULL,
    handled_by        VARCHAR(60),
    taken_at          DATETIME(3),
    sent_to_dispatch  BOOLEAN NOT NULL DEFAULT FALSE,
    reply             VARCHAR(500),
    resolved_at       DATETIME(3),
    version           INT NOT NULL DEFAULT 0,
    open_shipment BIGINT AS (CASE WHEN status <> 'RESOLVED' THEN shipment_id END) STORED,
    CONSTRAINT fk_complaints_shipment FOREIGN KEY (shipment_id) REFERENCES shipments (id),
    CONSTRAINT fk_complaints_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouses (id),
    UNIQUE KEY ux_complaint_open (open_shipment),
    KEY ix_complaints_warehouse (warehouse_id, status, created_at)
);

CREATE TABLE code_sequences (
    name        VARCHAR(30) PRIMARY KEY,
    next_value  BIGINT NOT NULL
);

INSERT INTO code_sequences (name, next_value) VALUES
    ('trip', 100), ('incident', 1000), ('tracking', 4100000), ('complaint', 1);

INSERT INTO risk_rules (code, label, description, points, threshold, unit, sort_order) VALUES
('NOT_DEPARTED', 'Hasn''t left yet',
 'A planned trip is past its departure time and the driver has not pressed Start trip. A heads-up from the threshold; needs action from the minutes set below.', 20, 10, 'min', 5),
('PROJECTED_LATE', 'Will be late',
 'A parcel will arrive after its promised time. Needs action from the minutes set below; points per minute late (threshold), up to the maximum.', 45, 1.5, 'pts/min', 10),
('DEADLINE_PRESSURE', 'Cutting it close',
 'Heads-up: a parcel will arrive within the threshold of its promised time, or only a few minutes after it.', 15, 15, 'min', 20),
('UNEXPECTED_STOP', 'Truck stuck on the road',
 'The truck has not moved for longer than the threshold while away from any stop.', 25, 8, 'min', 30),
('LOCATION_STALE', 'GPS lost', 'No position received for longer than the threshold.', 30, 5, 'min', 40),
('ROUTE_DEVIATION', 'Off route', 'The truck is further than the threshold from its planned road.', 20, 500, 'm', 50),
('LONG_STOP', 'Truck stuck at a stop', 'The truck has been at a stop longer than planned plus the threshold.', 15, 10, 'min', 60),
('PRIOR_DELAYS', 'Late before', 'Heads-up: a parcel on board was already late or re-attempted once.', 10, NULL, NULL, 70),
('BREAKDOWN', 'Breakdown', 'The driver reported a breakdown.', 60, NULL, NULL, 80);

INSERT INTO system_settings (setting_key, value, label, description) VALUES
('sla.at-risk-min', '15', 'Cutting it close (min)', 'A parcel arriving within this many minutes of its promised time is a heads-up (Watch).'),
('risk.late-action-min', '5', 'Late needs action from (min)', 'A parcel this many minutes or more past its promised time makes the trip Needs action and opens a "Will be late" incident.'),
('risk.not-departed-action-min', '30', 'Hasn''t left yet needs action from (min)', 'A planned trip this many minutes past its departure time, still not started, makes it Needs action.'),
('tracking.geofence-m', '120', 'Arrival radius (m)', 'A vehicle within this distance of its next stop is marked as arrived.'),
('tracking.persist-every-s', '60', 'Store location every (sim s)', 'Location history is stored at most once per vehicle per this many simulated seconds.'),
('tracking.retention-days', '30', 'Location retention (days)', 'Location history older than this is deleted.'),
('sim.speed', '30', 'Simulation speed', 'How many simulated seconds pass per real second.'),
('sim.paused', 'false', 'Simulation paused', 'When true, simulated time and vehicles stand still.'),
('sim.clock', '', 'Simulation clock', 'Last saved simulated time, restored on restart.');
