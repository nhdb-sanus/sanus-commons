# sanus-commons

Shared library of the SANUS microservices: what used to be copied into every repository is written and tested once. Java 21, Spring Boot 4.2, PostgreSQL.

| Need | Class | Summary |
|---|---|---|
| Configuration changed without a restart | `ConfigStore` | Global, environment, country, tenant and entity levels; versions, effective date, preview, rollback |
| Gradual rollout | `Features` | By country, tenant, role, organization, percentage or period |
| Fields and lists added without code | `Catalog`, `Forms` | Value checks, and JSON Schema to build a form |
| Lifecycle | `Flow` | States, transitions, roles, reason, second person, condition |
| Business rule | `Condition` | Missing data never grants a right |
| Message, document, export | `TextTemplate`, `Templates` | By language, as text, HTML or CSV, with protected values |
| Metadata and history | `RecordMeta`, `RecordStore` | Revision, logical deletion, retention, sealed history |
| Events | `Outbox` | Stored with the change, in order by key |
| Repeated request | `Idempotency` | Runs once, same answer |
| Caller, errors | `JwtActors`, `ProblemHandler` | Keycloak claims, RFC 9457 |
| Signature, pseudonym | `Signer` | ES256 and keyed hash, by OpenBao or by a local key for development |
| Call to another service | `ServiceAccount` | Token of the service, refusals translated |

## Use

```xml
<dependency>
    <groupId>com.i4u.synthi_ai.sanus</groupId>
    <artifactId>sanus-commons</artifactId>
    <version>0.2.1</version>
</dependency>
```

Beans and `commons_*` tables install themselves, after the migrations of the service and with their own Flyway history. A service that already has an error handler keeps it.

```java
record Trust(Flow flow, Catalog catalog, int minimumLevel) {}          // the schema

@Bean
ConfigType<Trust> trust() {
    return new ConfigType<>("trust", Trust.class, "config/trust.yml"); // the shipped values
}

Trust rules = config.get(type, Place.of(actor));                       // what applies to this caller
```

Complete examples: `src/test/resources/config/`.

## Countries

A deployment declares its country, and none is assumed. A country only writes its differences:

| Level | Target |
|---|---|
| `GLOBAL` | empty |
| `ENVIRONMENT` | `production` |
| `COUNTRY` | `KE` |
| `TENANT` | `KE/ministry-of-health` |
| `ENTITY` | `KE/ministry-of-health/ORG-KE-HOSP-000001` |

A deployment can also read the rules of another country, with `Place.country("RW")` or the `country` claim of the token.

## Create a service

```bash
python new_service.py ../my-service --service my-service --element MyElement --port 8099 --description "..."
```

The result compiles and passes its tests. Existing files are never overwritten.

## Settings

| Property | Default | Effect |
|---|---|---|
| `sanus.commons.country` | none, required | Country of the deployment, ISO 3166-1 alpha-2 |
| `sanus.commons.enabled` | `true` | `false`: no tables, no beans |
| `sanus.commons.environment` | `default` | Name of the ENVIRONMENT level |
| `sanus.commons.config.admin-roles` | empty | Without a role, `/api/v1/configurations` does not exist |
| `sanus.commons.config.tenant-roles` | empty | Roles limited to their own tenant |
| `sanus.commons.config.refresh` | `10s` | Delay before seeing a version published by another instance |
| `sanus.commons.outbox.poll`, `batch`, `retention` | `1s`, `200`, `7d` | Sending and retention |
| `sanus.commons.idempotency.retention` | `30d` | Beyond it, a repeat is a new request |
| `sanus.commons.signing.mode` | none | `VAULT` or `LOCAL`. Without it, no `Signer` |
| `sanus.commons.signing.keys`, `pseudonym-key`, `vault.*` | | Names of the keys in the vault, and how to reach it |
| `sanus.commons.service-account.token-uri`, `client-id`, `client-secret` | none | Without the first one, no `ServiceAccount` |

Metrics: `sanus.outbox.pending` and `sanus.outbox.oldest.seconds`. Alert on the second one.

## Limits

- `ConfigStore` holds no secret: use a secret manager.
- The history detects a change, it does not prevent it: whoever can write to the database can recompute the whole chain.
- After a purge, reasons and authors remain. Never write personal data in a reason.
- A refused event holds back the next ones of the same key, with no time limit.
- In a shipped YAML file, quote any code that looks like a number, a date or `NO`.

## Release

Change `<version>`, then push the tag `v<version>`. Development: `mvn verify`, with Docker.
