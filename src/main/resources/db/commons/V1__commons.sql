-- Library tables. They have their own Flyway history (commons_schema_history): no clash with the migrations of the service.
-- Rollback: DROP TABLE commons_config, commons_record, commons_revision, commons_outbox, commons_idempotency, commons_schema_history.

-- One row per published version, never modified. The version in force is the latest whose effective date has passed.
CREATE TABLE commons_config (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    type          varchar(80)  NOT NULL,
    level         varchar(20)  NOT NULL CHECK (level IN ('GLOBAL', 'ENVIRONMENT', 'COUNTRY', 'TENANT', 'ENTITY')),
    target        varchar(210) NOT NULL,
    version       int          NOT NULL CHECK (version > 0),
    body          json         NOT NULL,
    checksum      char(64)     NOT NULL,
    restored_from int,
    author        varchar(120) NOT NULL,
    reason        varchar(500) NOT NULL,
    effective_at  timestamptz  NOT NULL,
    created_at    timestamptz  NOT NULL,
    UNIQUE (type, level, target, version)
);

-- Common metadata. In columns: what is searched or enforced. The rest is in details, shaped by RecordMeta.
CREATE TABLE commons_record (
    element          varchar(60)  NOT NULL,
    record_id        uuid         NOT NULL,
    revision         int          NOT NULL CHECK (revision > 0),
    reference        varchar(120),
    status           varchar(60),
    tenant_id        varchar(100),
    organization_oid varchar(100),
    visibility       varchar(20)  NOT NULL,
    data_class       varchar(20)  NOT NULL,
    created_at       timestamptz  NOT NULL,
    created_by       varchar(120) NOT NULL,
    updated_at       timestamptz  NOT NULL,
    updated_by       varchar(120) NOT NULL,
    deleted_at       timestamptz,
    deleted_by       varchar(120),
    deleted_reason   varchar(500),
    purge_at         timestamptz,
    legal_hold       boolean      NOT NULL DEFAULT false,
    details          jsonb        NOT NULL,
    PRIMARY KEY (element, record_id),
    UNIQUE (element, reference)
);
CREATE INDEX commons_record_purge ON commons_record (purge_at) WHERE purge_at IS NOT NULL AND NOT legal_hold;

-- Chained history: each row seals the previous one. A purge clears body but keeps its checksum, so the chain can still be verified.
CREATE TABLE commons_revision (
    element        varchar(60)  NOT NULL,
    record_id      uuid         NOT NULL,
    revision       int          NOT NULL,
    action         varchar(60)  NOT NULL,
    status_from    varchar(60),
    status_to      varchar(60),
    actor          varchar(120) NOT NULL,
    reason         varchar(500),
    correlation_id varchar(100),
    at             timestamptz  NOT NULL,
    body           json,
    body_checksum  char(64)     NOT NULL,
    checksum       char(64)     NOT NULL,
    PRIMARY KEY (element, record_id, revision)
);

CREATE TABLE commons_outbox (
    sequence        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id        uuid         NOT NULL UNIQUE,
    topic           varchar(200) NOT NULL,
    message_key     varchar(200) NOT NULL,
    event_type      varchar(120) NOT NULL,
    correlation_id  varchar(100),
    payload         text         NOT NULL,
    created_at      timestamptz  NOT NULL,
    attempts        int          NOT NULL DEFAULT 0,
    next_attempt_at timestamptz  NOT NULL,
    last_error      varchar(500),
    published_at    timestamptz
);
CREATE INDEX commons_outbox_pending ON commons_outbox (topic, message_key, sequence) WHERE published_at IS NULL;
CREATE INDEX commons_outbox_done ON commons_outbox (published_at) WHERE published_at IS NOT NULL;

CREATE TABLE commons_idempotency (
    scope            varchar(120) NOT NULL,
    key              varchar(200) NOT NULL,
    request_checksum char(64)     NOT NULL,
    response         json,
    created_at       timestamptz  NOT NULL,
    PRIMARY KEY (scope, key)
);
CREATE INDEX commons_idempotency_age ON commons_idempotency (created_at);
