# @service@

@description@

Port @port@, database `@database@`, events `@topic@.changed.v1`. Created from the `sanus-commons` template.

## API

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/@path@` | Create. `Idempotency-Key` header: a repeat returns the same answer |
| GET | `/api/v1/@path@`, `/{id}` | List, read. `ETag` gives the revision |
| POST | `/api/v1/@path@/{id}/transitions` | Change state. `If-Match` header with the ETag that was read |
| GET | `/api/v1/@path@/{id}/history` | Sealed history |
| | `/api/v1/configurations/@element@` | Rules, versions, preview, rollback |

States, transitions, roles, fields and retention: `src/main/resources/config/@element@.yml`.

## Variables

| Variable | Default |
|---|---|
| `SANUS_COUNTRY` | none, required: ISO 3166-1 alpha-2 |
| `DB_PASSWORD` | none, required |
| `DB_URL`, `DB_USERNAME`, `KAFKA_BOOTSTRAP_SERVERS`, `KEYCLOAK_ISSUER_URI`, `CONFIG_SERVER_URI` | local addresses |
| `SANUS_ENVIRONMENT` | `default` |

## Deployment

Add `services/@service@.yaml` to `cicd-gitops-service`:

```yaml
name: @service@
port: @port@
needs: [postgres, kafka]
database: @database@
```

Development: `mvn verify`, with Docker for PostgreSQL.
