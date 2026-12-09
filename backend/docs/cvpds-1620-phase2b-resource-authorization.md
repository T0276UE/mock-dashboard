# CVPDS-1620 Phase 2B: Resource Authorization Foundation

## Implementation summary

Phase 2B adds reusable PostgreSQL-profile resource authorization and management-tree relationship checks. Existing permission resolution, identity, customer assignment, Spring Security, session responses, and the organization-wide `users:read` policy for `GET /api/v1/users` remain the sources of truth.

No public permission-administration or development-provisioning endpoint was added. The command-line utility is disabled by default and is only registered with `postgres` plus `development-auth`, without `production`, with the explicit opt-in property, and in a non-web application.

## Existing implementation reused

- `AuthenticatedMarketplaceUserService` resolves the actor from the authenticated `MarketplaceUserPrincipal` and reloads authoritative active identity and organization data.
- `EffectivePermissionsResolver` remains responsible for effective grants, definition activity, expiry, revocation, and scope matching.
- `PermissionGrantRepository` remains responsible for transactional grants/revocations, state-version checks, and append-only audit events.
- `IdentityService` and `IdentityRepository` provide active identity, current published management-tree, and current customer-assignment reads.
- `UserHierarchyService` now reads the current `management_tree_head` and matching `management_tree_snapshot`; it does not add a hierarchy representation or table.
- Existing Spring Security response handling, CSRF behavior, session contracts, and user-list enforcement remain unchanged.

## Authorization architecture

```mermaid
flowchart LR
    S[Spring Security Authentication] --> I[AuthenticatedMarketplaceUserService]
    I --> P[PermissionAuthorizationService]
    P --> E[EffectivePermissionsResolver]
    P --> H[UserHierarchyService]
    H --> T[management_tree_head + current snapshot]
    P --> R[IdentityService / resource assignments]
    R --> C[Current customer_access assignments]
    E --> G[PermissionGrantRepository / permission state]
    G --> D[(Permission catalog and direct grants)]
```

`PermissionAuthorizationService` exposes checks for effective permission, self, same-organization target, direct-report target, direct-or-transitive managed target, managed-target action permission, and customer assignment plus action permission. It never trusts a frontend actor UUID, organization, role, or permission string as authority. An authenticated actor and applicable target must be active. A target must be in the actor's organization; hierarchy-based target checks additionally require the corresponding current-tree relationship.

The following concepts remain separate: role, management relationship, customer assignment, effective action permission, and permission-granting authority. Administrator status does not bypass permission or resource checks. `users:read` is explicitly rejected as authorization for managed-user operations; global permissions are not accepted as authorization for managed-user resources.

## Management hierarchy integration

`UserHierarchyService.relationship(actorId, subjectId)` classifies `SELF`, `DIRECT_REPORT`, `TRANSITIVE_DESCENDANT`, `UNRELATED`, `CROSS_ORGANIZATION`, `MISSING_HIERARCHY`, and `INVALID_HIERARCHY`. It uses the current published snapshot only, verifies that every user on the requested ancestry path exists, is active, and belongs to the organization, and detects cycles or missing edges on that path. An inactive or malformed entry on a separate branch does not unnecessarily deny an otherwise valid path; it cannot grant access to that branch. Cross-organization and missing IDs on the requested path are invalid. Database failures are not converted into successful relationship results.

The pre-existing local/legacy `managesUser(String, String)` entry point is retained for compatibility; the PostgreSQL authorization path uses the UUID-based published-tree methods.

## Provisional development policies

These are development policies, not approved production policy:

| Permission | Allowed scope | Additional resource check |
|---|---|---|
| `users:read` | organization | Actor organization must match the requested organization; existing user-list policy remains organization-wide |
| `customer-access:read` | organization | Managed target must be active, same-organization, and a direct or transitive descendant |
| `customers:read` | customer | Current customer assignment and matching effective permission |
| `vehicles:read` | customer | Current customer assignment and matching effective permission |
| `vehicles:upload` | customer | Current customer assignment and matching effective permission |
| `dashboard:view` | global | Global scope alone does not authorize organization-owned resources |
| `profile:read` | self | Target must be the authenticated actor |
| `profile:update` | self | Target must be the authenticated actor |
| `products:read` | global | Provisional only if the product catalog is not tenant-specific |

No other permission/scope combinations are accepted by the reusable authorization service. In particular, `users:update` was not introduced. Customer assignment and action permission are both required; neither implies the other. Customer assignments are not inherited through management relationships.

The existing `customer_access` data does not independently establish customer-to-organization ownership. Therefore these checks do not claim complete tenant-ownership enforcement for customer IDs.

## Development provisioning

The opt-in provisioning utility selects only the existing definitions `users:read`, `customer-access:read`, `customers:read`, `vehicles:read`, and `vehicles:upload`. It changes only their `direct_assignment_allowed` flags, grants those five permissions to one selected manager, and scopes the grants to that manager's organization/currently assigned customer. It does not grant permissions to the subordinate or administrator, add catalog entries, modify user roles, create customer assignments, or expose an HTTP endpoint.

The runner and service both require `postgres & development-auth & !production`, the existing `authorization.development-provisioning.enabled=true` opt-in, and non-web execution (`spring.main.web-application-type=none`). A production profile cannot satisfy the profile expression even if the opt-in flag is accidentally set. The service repeats these guards before public operations and validates the expected direct database host, `neondb`/`public`, SSL, and `channelBinding=require` before any database read/write operation.

Before any writes it requires:

- The exact `EXPECTED_NEON_TEST_HOST` to match the host in the configured JDBC URL.
- A direct (not pooler) connection, `current_database() = neondb`, and `current_schema() = public`.
- A live PostgreSQL SSL session and `channelBinding=require` in the JDBC URL.
- Three active identities in the same organization: non-admin manager, transitive active subordinate, and admin; plus the selected customer's current assignment to the manager.
- The subordinate and admin must lack effective `users:read`; none of the selected identities may already have active grants for any of the five selected definitions.

The utility captures original catalog flags, catalog-row transaction IDs after enabling assignment, pre-write permission versions and grants for the three selected identities, relevant existing audit events and an audit-event count, and all created grant IDs in a JSON snapshot before the provisioning transaction can commit. Snapshots are written atomically to the dedicated, Git-ignored `backend/.development-provisioning/` directory by default, configurable with `authorization.development-provisioning.snapshot-directory`; they are never stored under `target/`. Each provisioning run gets a UUID snapshot ID, so a prior recovery record is not overwritten. Each grant/revoke goes through `PermissionGrantRepository`, sharing the enclosing transaction and its expected-version checks and append-only grant/revoke audit events. A snapshot-write or database failure rolls back the database transaction; a snapshot left by a failed commit is safe to clean because cleanup verifies its recorded grant IDs against the audit log.

Cleanup matches the exact grant IDs, actor, target, permission, scope, reason, and grant state-version recorded for that run; it never revokes other grants or resets permission-state versions. Before restoring a catalog flag it locks and checks the catalog row against the snapshot's original/provisioned value and row version. If another writer changed the row, or unrelated active grants now depend on the enabled definition, cleanup refuses the catalog restoration and rolls back rather than overwriting the subsequent change. The snapshot remains available after cleanup.

### Running the utility

Run from the repository root. `application.yml` imports optional `.env` files; exported environment variables take precedence. `DATABASE_URL` is parsed by the existing PostgreSQL configuration into JDBC URL/username/password, and its SSL query parameters are retained. The parser requires exactly one `sslmode=require`, `verify-ca`, or `verify-full`. Do not put credentials in command arguments or paste them into logs.

First perform the read-only inspection:

```sh
mvn -f backend/pom.xml \
  -Dspring-boot.run.arguments="--server.port=0 --spring.main.web-application-type=none --spring.flyway.enabled=false --spring.profiles.active=postgres,development-auth --authorization.development-provisioning.enabled=true --authorization.development-provisioning.action=inspect" \
  spring-boot:run
```

After selecting actual IDs from the inspection output, explicitly provision using those active identities and an actual current customer assignment:

```sh
mvn -f backend/pom.xml \
  -Dspring-boot.run.arguments="--server.port=0 --spring.main.web-application-type=none --spring.flyway.enabled=false --spring.profiles.active=postgres,development-auth --authorization.development-provisioning.enabled=true --authorization.development-provisioning.action=provision --authorization.development-provisioning.manager-user-id=<MANAGER_UUID> --authorization.development-provisioning.subordinate-user-id=<TRANSITIVE_SUBORDINATE_UUID> --authorization.development-provisioning.administrator-user-id=<ADMIN_UUID> --authorization.development-provisioning.customer-id=<ASSIGNED_CUSTOMER_ID>" \
  spring-boot:run
```

Cleanup uses the same configured database and the exact snapshot path:

```sh
mvn -f backend/pom.xml \
  -Dspring-boot.run.arguments="--server.port=0 --spring.main.web-application-type=none --spring.flyway.enabled=false --spring.profiles.active=postgres,development-auth --authorization.development-provisioning.enabled=true --authorization.development-provisioning.action=cleanup --authorization.development-provisioning.snapshot-id=<SNAPSHOT_UUID>" \
  spring-boot:run
```

The provisioning command prints the generated snapshot UUID; retain it for cleanup. Set `authorization.development-provisioning.snapshot-directory` only to a dedicated directory outside every Maven `target/` directory, and ensure any in-repository override is Git-ignored. Do not run `provision` until the target preflight succeeds. No provisioning occurred in this corrective increment, so no user IDs or grants are recorded here.

## Database validation and changes

No database write, migration, seed, catalog-flag change, grant, or cleanup occurred in this corrective increment. Flyway remained disabled. The designated Neon test-authorization branch was previously reported as successfully migrated through V8; this increment did not reconnect or independently verify its live history/schema, so live post-migration validation remains **pending**. No migration was reapplied or changed.

Keep migration phases distinct: `NeonV7MigrationReadinessTest.verifiesDesignatedDatabaseIsReadyReadOnly` is a **pre-migration** readiness assertion that expects V7 and V8 history rows and permission grant objects to be absent. It must not be used as post-migration validation against the branch already migrated through V8. The same test class has a separately gated migration-applying test; do not enable or run it for this branch. Post-migration validation belongs to the V8 schema contract/catalog tests and `PermissionGrantPostgresIntegrationTest` against the designated branch, with Flyway still disabled.

The prior Phase 2B read-only inspection attempt failed before a PostgreSQL session was established. The first driver exception was `org.postgresql.util.PSQLException: The connection attempt failed`; its nested exception was `java.io.EOFException` in `org.postgresql.core.v3.ConnectionFactoryImpl.enableSSL` (`PGStream.receiveChar`). The driver was PostgreSQL JDBC 42.7.14, and the application was using Java 27.0.1. No SQL ran. This is an SSL startup/negotiation disconnect, not evidence of an invalid password or a live V8 validation result. This corrective increment did not repeat the connectivity check; live post-migration validation remains pending. No native `psql` comparison was performed.

For IT/network support, provide the sanitized direct Neon hostname through the approved private channel, timestamp, client/JDBC version, required SSL mode and `channelBinding=require`, and the exception chain above. Ask them to check firewall/proxy/VPN/TLS inspection logs for the database SSLRequest being closed/reset before PostgreSQL returns its SSL response. When connectivity is restored, confirm the target read-only and run the post-migration V8 validation described above; do not run the V7/V8 pre-migration readiness assertion on this already-migrated branch.

## Validation results

- Full backend suite: `mvn -f backend/pom.xml clean test` — **112 tests, 0 failures, 0 errors, 19 skipped** (93 executed and passed).
- Tests cover resolver policy and failure behavior, organization and customer scope, hierarchy self/direct/transitive/unrelated/cross-organization/missing/invalid/inactive-path cases, cleanup grant auditing and catalog restoration, production/web provisioning rejection, user-list authorization, and PostgreSQL-profile endpoint isolation.
- The 19 skips include 14 live PostgreSQL grant integration tests, 2 Neon pre-migration readiness/migration-gated tests, 2 PostgreSQL customer-flow tests, and 1 catalog-schema test. They are not post-migration V8 validation.
- Compilation targets Java 21 (`maven.compiler.release=21`), but the available runtime was OpenJDK **27.0.1**; no Java 21 installation was available.
- No live PostgreSQL integration test ran successfully.

## Existing behavior preserved

- Existing organization-wide `users:read` behavior for `GET /api/v1/users`.
- Existing session DTOs, development identity mechanism, authentication/authorization response handling, CSRF protection, token exchange, and user-list SQL organization filtering.
- Existing permission catalog/grant lifecycle and append-only audit trail.
- Existing published management-tree format and publication mechanism.
- No V6–V8 migration edits, no new migration/table, no frontend changes, no automatic admin bypass, and no public permission-administration API.
- Phase 2B test deliverables include `PostgresUserHierarchyServiceTest`, `DevelopmentPermissionProvisioningServiceTest`, `PermissionAuthorizationServiceTest`, `UserHierarchyServiceTest`, `PostgresUserListAuthorizationIntegrationTest`, and `PostgresDevEndpointIsolationTest`.

## Dependencies and next increment

- CVPDS-1617 permission administration can consume the managed-target/resource-boundary checks; grant/revoke authority remains a separate policy and is not inferred from manager/admin status.
- CVPDS-1618 customer-access integration must preserve the separate assignment and action-permission checks and account for the missing customer-to-organization ownership relation.
- Using the prior V8-applied status, run only post-migration validation (V8 schema/catalog contracts and controlled transactional PostgreSQL integration tests) when the designated Neon branch is reachable; do not rerun the V7/V8 pre-migration readiness assertion or apply migrations.
- After post-migration V8 validation succeeds, provision the controlled development scenario and verify authorized manager, no-permission subordinate, admin-without-effective-permission, and assigned/unassigned customer cases against PostgreSQL.
- The next implementation increment should apply these service-boundary checks to specifically selected customer-access, user-management, and vehicle operations without enabling unrelated endpoints.
- Production policies for hierarchy visibility, tenant ownership, direct permission assignment, and product-catalog scope remain to be selected and approved.
