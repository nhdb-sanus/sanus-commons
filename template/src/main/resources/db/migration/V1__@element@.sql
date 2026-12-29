-- Business fields only. State, owner, dates, authors and history are in the commons_* tables.
-- Rollback: DROP TABLE @element@;
CREATE TABLE @element@ (
    id    uuid PRIMARY KEY,
    label varchar(200) NOT NULL
);
