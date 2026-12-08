# CVPDS-1620 Phase 2D.1: Customer-Assignment Write Enforcement

## Implementation summary

`PUT /api/v1/users/{userId}/customers` is now handled by a dedicated PostgreSQL
development-auth service instead of the legacy role-only `requireAdmin` path.
The existing request shape (`{"customerIds":[...]}`), full-replacement meaning,
and string-array response are retained. The operation authorizes the authenticated
Marketplace principal, requires an effective organization-scoped
`customer-access:update` grant, verifies the active same-organization target is
a direct or transitive descendant, validates the requested replacement as a
whole, and only then persists changes.

The change does not add a route, migration, startup seed, automatic grant, public
grant/revoke API, frontend change, or permission-audit event. Role and manager
mutation paths still use their existing controls and remain denied by the
PostgreSQL security configuration.

## Provisional development permission

This definition is for isolated development/test use only. It is not part of the
approved production catalog or the existing nine-key seed.

| Code | Resource | Action | Description | Scope | Risk |
|---|---|---|---|---|---|
| `customer-access:update` | `customer-access` | `update` | Modify customer assignments of authorized subordinates. | `organization:<actor-organization-uuid>` | elevated |

`PermissionAuthorizationService` recognizes this code only at the actor's own
organization scope. The historical nine-key development seed and applied V6–V8
migrations are unchanged. The definition and direct grant in the PostgreSQL
integration test are test fixtures inside the test transaction; application
startup does not insert the definition or grant.

For an explicitly controlled development run only, the existing
`postgres & development-auth & !production`, non-web, opt-in provisioning utility
supports the `provision-customer-assignment-write` action. It inserts the exact
provisional definition if absent, provisions one organization-scoped manager
grant, and writes the existing recovery snapshot. The existing cleanup action
revokes that grant with its grant-history audit trail and restores the
direct-assignment flag; it intentionally leaves the catalog definition present
but non-assignable. This action was not executed for this increment.

This permission is not interchangeable with `customer-access:read`,
`customers:read`, `users:read`, legacy `customers:manage` or `users:manage`, an
administrator role, a customer assignment, or permission-administration
authority. Management relationships determine which target can be acted on;
they do not grant an action permission or permit permission grants.

## API-to-permission matrix

| API | Required effective permission | Resource boundary | Availability |
|---|---|---|---|
| `GET /api/v1/users` | `users:read` at `organization:<actor-org>` | Active actor and visible active hierarchy descendants | Existing Phase 2C policy |
| `GET /api/v1/users/{userId}/customers` | `customer-access:read` at `organization:<actor-org>` | Self or direct/transitive same-org descendant; response is target assignments intersected with actor assignments | Existing Phase 2C policy |
| `PUT /api/v1/users/{userId}/customers` | `customer-access:update` at `organization:<actor-org>` | Active direct/transitive descendant; every added and removed assignment must be in actor's current customer assignments | Authenticated PostgreSQL `development-auth` only |
| Role, manager, VIN, and other unmapped mutations | None enabled by this increment | Denied | Deny by default |

The PUT matcher is explicit. It does not enable `/api/v1/users/**` mutations.
Spring Security's existing CSRF protection and session/principal contracts are
unchanged. Production and other unsupported profiles cannot reach the
provisional write operation.

## Authorization rules

All the following are required:

1. The authenticated principal is a `MarketplaceUserPrincipal` for an active
   Marketplace user. The actor ID comes only from this principal.
2. The actor has an effective, active, unexpired, unrevoked
   `customer-access:update` grant scoped to the actor's own organization.
3. The target exists, is active, and belongs to the same organization.
4. The current published management-tree snapshot identifies the target as the
   actor's direct report or transitive descendant. Self, upward, unrelated,
   cross-organization, missing-tree, and malformed-tree cases are denied.
5. The requested customer IDs pass the existing development `CustomerCatalog`
   validation.
6. Every membership addition and removal is within the actor's current
   `customer_access` assignments.

The check uses the existing effective-permission resolver and hierarchy
service. It does not infer authority from a role, session permission string,
management edge, assignment alone, or a read permission.

## Full-replacement validation and response

The service loads the current target assignments, requested assignments, and
actor assignments, then computes:

```text
added   = requested - existing_target
removed = existing_target - requested
```

The whole request is rejected with a generic 403 if either set contains an ID
outside the actor's current assignments. No unauthorized ID is included in the
error. Unknown or blank IDs are rejected with a generic 400. Duplicate valid
IDs are normalized to one canonical catalog ID.

Persistence applies the complete requested set, but the repository only deletes
and inserts actual membership differences, preserving unchanged rows (including
their existing `granted_by` value). A no-op replacement does not rewrite
assignments. Successful responses preserve the existing string-array shape but
include only target assignments that are also in the actor's scope.

The Phase 2C GET contract filters target assignments to the actor-visible
intersection. This endpoint remains a full replacement, not a partial update.
Therefore a client that sends the filtered GET response as the PUT replacement
may unintentionally request removal of a hidden target assignment; that removal
will be rejected rather than silently applied. Johann and the frontend team must
jointly decide whether the client should preserve hidden assignments, obtain a
separately authorized full view, or adopt an explicitly designed patch contract
in a later increment. This implementation does not silently change the API
semantics.

## Transaction and concurrency

The service transaction encloses authentication-related authorization checks,
current-assignment reads, delta validation, and persistence. It first validates
the actor/target permission and captures target and actor assignment snapshots.
It then locks actor and target `app_user` rows in UUID order, takes a shared lock
on the current management-tree head, and takes a shared lock on an existing
actor permission state row before repeating authorization and assignment reads.
If either assignment snapshot changed while the locks were acquired, the
request returns 409 and must be reloaded/retried; it does not overwrite the
concurrent change. The repository also locks the target row before applying its
set difference.

The repository changes only validated additions/removals, and database failures
propagate so Spring rolls back the transaction. Authorization or validation
failure never reaches persistence. The service does not write
`user_permission_grant`, `user_permission_state`, or
`permission_audit_event`.

No separate customer-assignment audit log is present in the inspected
PostgreSQL implementation. The existing `granted_by` field is retained for new
assignments; a dedicated audit requirement and deletion-history policy remain
follow-up decisions. Permission-audit events are not misused for assignment
changes.

## Authorization sequence

```mermaid
sequenceDiagram
    actor Client
    participant Security as Spring Security / CSRF
    participant Controller as PostgresAccessController
    participant Write as CustomerAssignmentWriteService
    participant Auth as PermissionAuthorizationService
    participant Resolver as EffectivePermissionsResolver
    participant Hierarchy as UserHierarchyService
    participant DB as IdentityRepository / PostgreSQL

    Client->>Security: PUT /api/v1/users/{id}/customers + session + CSRF
    Security->>Controller: Authenticated Marketplace principal
    Controller->>Write: replace customer assignments
    Write->>DB: Lock actor/target users, hierarchy head, permission state
    Write->>Auth: Require customer-access:update at actor organization
    Auth->>Resolver: Resolve effective direct grant
    Resolver-->>Auth: Active, unexpired, unrevoked exact scope
    Auth->>Hierarchy: Validate active same-org descendant
    Hierarchy-->>Auth: Direct/transitive descendant or deny
    Write->>DB: Load current target and actor customer assignments
    Write->>Write: Validate IDs and all additions/removals
    alt Authorized full replacement
        Write->>DB: Persist only membership differences in same transaction
        DB-->>Client: Visible assignment string array
    else Denied or invalid
        Write-->>Client: Generic 403 / 400; no assignment write
    end
```

## API examples

Examples assume the existing development-auth session and CSRF cookie/token have
already been obtained. The identifiers below are known development catalog
fixtures, not production customer-ownership proof.

Authorized full replacement for a visible report:

```sh
curl -b cookies.txt -c cookies.txt \
  -X PUT 'http://localhost:8080/api/v1/users/<report-uuid>/customers' \
  -H 'Content-Type: application/json' \
  -H 'X-XSRF-TOKEN: <csrf-token>' \
  --data '{"customerIds":["CUST-000124","CUST-000208"]}'
```

Example success response (only assignments visible to the actor):

```json
["CUST-000124","CUST-000208"]
```

An unauthorized customer addition, a removal outside actor scope, a read-only
grant, an administrator role without the write grant, or an unrelated target is
denied:

```http
HTTP/1.1 403 Forbidden
```

```json
{
  "status": "FORBIDDEN",
  "message": "The required permission or customer scope is not granted."
}
```

Unknown or blank customer identifiers are rejected without echoing the ID:

```http
HTTP/1.1 400 Bad Request
```

## Automated tests

Focused tests cover organization-scoped update permission vs. read/admin,
effective-grant expiry and revocation, direct/transitive hierarchy boundaries,
inactive and cross-organization targets, allowed additions/removals,
unauthorized additions/removals, mixed replacement rejection, hidden existing
assignments, response filtering, invalid customer IDs, transaction lock order,
concurrent-change conflict, persistence-failure propagation, CSRF,
unauthenticated access, unsupported-profile denial, and isolated PostgreSQL
fixtures for the provisional definition/grant, persisted assignment diffs, and
rollback after a database failure.

PostgreSQL integration tests are guarded by the existing designated-development
system property and use transaction-local randomized identities/fixtures.
Execution results for this increment: `mvn -f backend/pom.xml clean test`
completed successfully: **147 tests, 0 failures, 0 errors, 22 skipped**. The
focused authorization, endpoint, and provisioning cases are included in this
full run.

## Validation and remaining decisions

- Applied Flyway migrations V6–V8: unchanged.
- Live PostgreSQL execution for this increment: **pending**. The 16 tests in
  `PermissionGrantPostgresIntegrationTest`, the customer-assignment rollback
  integration test, and other environment-gated database tests were skipped
  because the designated-development system property was not supplied. No
  shared development database was provisioned or modified.
- Production customer ownership: `customer_access` has no customer-to-
  organization relation. The implementation is constrained to the existing
  controlled development `CustomerCatalog` and actor assignment intersection;
  it does not claim production tenant isolation.
- Customer ownership source, production permission approval/scope, and
  customer-assignment audit history need explicit decisions before production
  enablement.
- Frontend full-replacement behavior must be jointly resolved with Johann due
  to Phase 2C's filtered customer-access read contract.
- Consolidate live Neon end-to-end testing in Phase 2F.
