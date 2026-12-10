# CVPDS-1620 Phase 2C: Hierarchy-Aware Read Enforcement

## Implementation summary

The PostgreSQL Marketplace now checks both the authenticated actor's effective organization-scoped permission and the actor's current published management-tree authority before returning user or customer-assignment data. The user-list query is constrained by organization, active status, and the set of visible user IDs in SQL. A missing or malformed hierarchy snapshot falls back to the independently authorized actor row only; it never broadens visibility.

Customer assignment remains separate from action permission. Self reads return the actor's current assignments. For a direct or transitive subordinate, returned customer IDs are restricted to the intersection of the target's assignments and the actor's current assignments. This intersection is an explicitly named development policy and can be replaced when the production administrative visibility policy is decided.

## API-to-permission matrix

| API | Required effective permission | Resource boundary |
|---|---|---|
| `GET /api/v1/users` | `users:read` at `organization:<actor-organization-uuid>` | Active actor's own user row and active direct/transitive descendants in that same organization, from the current published hierarchy |
| `GET /api/v1/users/{userId}/customers` | `customer-access:read` at `organization:<actor-organization-uuid>` | Active self or active same-organization direct/transitive descendant; subordinate assignments are intersected with the actor's assignments |
| `PUT /api/v1/users/{userId}/customers` | Not enabled | Denied pending a later mutation phase |
| Role and manager mutation routes | Not enabled | Denied pending later phases |
| VIN reads/uploads and other unmapped business routes | Not enabled | Denied |

Administrator role does not bypass permission, organization, or hierarchy checks. No request parameter, header, legacy frontend permission string, or customer assignment is treated as proof of the actor's permission.

This development policy replaces Phase 1's provisional organization-wide visibility for `GET /api/v1/users`. Whether production users should see an entire organization or only their management hierarchy remains a business-policy decision.

## Visibility policies

### User listing

- The authenticated Marketplace principal is reloaded and must identify an active user.
- `users:read` must be effective at the actor's organization scope.
- The hierarchy service reads the current published snapshot once per request and builds one visible-ID set. Only active descendants whose complete path to the actor and root is present, active, same-organization, and acyclic are included.
- Self remains visible independently when the snapshot is missing or invalid. No subordinate rows are included in those cases.
- Invalid unrelated branches do not deny valid paths, but they are not exposed. Cross-organization references and inactive/missing ancestors cannot add visible users.
- `IdentityRepository` applies `organization_id`, `status = 'ACTIVE'`, and the visible-ID set at the SQL boundary. The controller does not fetch unrestricted user rows for frontend filtering.
- Returned manager IDs are included only when the manager is also visible.

### Customer-access reads

- The actor must hold `customer-access:read` at their own organization scope.
- The target must be active and in the actor's organization.
- Only `SELF`, `DIRECT_REPORT`, and `TRANSITIVE_DESCENDANT` relationships are accepted. Unrelated targets and managers/upward targets are denied.
- Self receives their existing customer IDs. Subordinate reads return `target assignments ∩ actor assignments`, retaining the target assignment ordering.
- Customer assignments do not create or inherit effective action permissions, grant administration authority, or establish customer-to-organization ownership.

## Authorization sequence

```mermaid
sequenceDiagram
    actor Browser
    participant Security as Spring Security
    participant Controller as PostgresAccessController
    participant Authz as PermissionAuthorizationService
    participant Resolver as EffectivePermissionsResolver
    participant Hierarchy as UserHierarchyService
    participant Identity as IdentityService / IdentityRepository

    Browser->>Security: GET /api/v1/users
    Security->>Controller: Authenticated Marketplace principal
    Controller->>Authz: require current organization users:read
    Authz->>Resolver: Check actor's effective organization grant
    Resolver-->>Authz: allow / deny
    Controller->>Hierarchy: Resolve visible IDs from current published snapshot
    Hierarchy->>Identity: Load active organization statuses and current tree
    Identity-->>Hierarchy: One current tree + active status map
    Hierarchy-->>Controller: Self + valid descendants (or self only)
    Controller->>Identity: Query profiles by organization, active status, visible IDs
    Identity-->>Browser: Visible user rows only

    Browser->>Security: GET /api/v1/users/{id}/customers
    Security->>Controller: Authenticated Marketplace principal
    Controller->>Authz: Require customer-access:read + same-org target + allowed relationship
    Authz->>Resolver: Check actor's effective organization grant
    Resolver-->>Authz: allow / deny
    Authz->>Hierarchy: Classify current published-tree relationship
    Hierarchy-->>Authz: SELF / direct / transitive / denied
    Controller->>Identity: Read self assignments or target ∩ actor assignments
    Identity-->>Browser: Existing response shape (string array)
```

## Classes and methods changed

- `PostgresAccessController.getUsers` now gets the actor's hierarchy-visible IDs and passes them to a filtered identity query.
- `PostgresAccessController.getUserCustomers` now requires authentication and delegates permission, target, organization, and relationship checks before reading assignments.
- `PermissionAuthorizationService.visibleUsers` delegates visible-set resolution; `requireCustomerAccessReadTarget` requires `customer-access:read` at the actor organization and permits only self/direct/transitive targets.
- `UserHierarchyService.visibleUsers` reads the current published snapshot once, validates active ancestry, and returns visible IDs plus visible manager links. Invalid/missing hierarchy data leaves self only.
- `IdentityService.listAccessUsers(UUID, Set<UUID>, Map<UUID, UUID>)` and `IdentityRepository.findActiveUserProfiles(UUID, Set<UUID>)` maintain SQL-boundary filtering.
- `IdentityService.intersectCustomerAssignments` implements the named, reusable development intersection policy without changing assignments.
- `SecurityConfig` permits only authenticated `GET /api/v1/users/{userId}/customers` in the PostgreSQL/development-auth configurations; broader user routes and mutations remain denied.
- `DevelopmentPermissionProvisioningRunner` and `DevelopmentPermissionProvisioningService` support a dedicated `provision-user-visibility` action that provisions only `users:read` and `customer-access:read`, both at organization scope. It retains the existing guarded target, transaction, grant repository, version, audit, snapshot, and cleanup lifecycle. Snapshot records include the created grant IDs, scopes, resulting state versions, and exact grant audit-event IDs.

## API examples

Assume the development-auth session cookie has already been established through the existing CSRF-protected development session flow.

Authorized hierarchy-limited user listing:

```sh
curl -b "$SESSION_COOKIE" http://localhost:8080/api/v1/users
```

The response contains only visible rows, for example:

```json
[
  {"userId":"<actor-uuid>","name":"Manager","managerUserId":null,"role":"user","permissions":[],"status":"active"},
  {"userId":"<direct-report-uuid>","name":"Direct report","managerUserId":"<actor-uuid>","role":"user","permissions":[],"status":"active"}
]
```

Authorized customer-access read for self or a visible subordinate:

```sh
curl -b "$SESSION_COOKIE" http://localhost:8080/api/v1/users/<visible-user-uuid>/customers
```

The existing JSON-array response format is preserved:

```json
["CUSTOMER-100","CUSTOMER-200"]
```

Unauthenticated requests receive `401`. An authenticated actor missing the required permission, outside the target's organization, or requesting an unrelated/upward target receives `403`. Database and resolver dependency failures use the existing sanitized `503` response.

## Development provisioning and cleanup

No grants were provisioned in this implementation run. When the designated Neon development branch is available, the guarded command below can provision exactly the two Phase 2C read permissions for one non-admin manager, using a transitive subordinate and an admin as the audit actor. All three identities must be active and in the same organization; subordinate and admin must have no effective `users:read`. The action does not require or modify customer assignments.

Run read-only candidate inspection first:

```sh
mvn -f backend/pom.xml \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none --spring.flyway.enabled=false --spring.profiles.active=postgres,development-auth --authorization.development-provisioning.enabled=true --authorization.development-provisioning.action=inspect" \
  spring-boot:run
```

Provision only the two organization-scoped permissions:

```sh
mvn -f backend/pom.xml \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none --spring.flyway.enabled=false --spring.profiles.active=postgres,development-auth --authorization.development-provisioning.enabled=true --authorization.development-provisioning.action=provision-user-visibility --authorization.development-provisioning.manager-user-id=<MANAGER_UUID> --authorization.development-provisioning.subordinate-user-id=<TRANSITIVE_SUBORDINATE_UUID> --authorization.development-provisioning.administrator-user-id=<ADMIN_UUID>" \
  spring-boot:run
```

The runner confirms the exact configured direct Neon host, `neondb`, `public`, SSL, channel binding, and non-web development profiles before provisioning. It prints a snapshot UUID and each grant ID, scope, state version, and audit-event ID. Snapshots are written to the configurable, Git-ignored development snapshot directory outside Maven `target`.

Cleanup uses the same protected connection settings and snapshot UUID:

```sh
mvn -f backend/pom.xml \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none --spring.flyway.enabled=false --spring.profiles.active=postgres,development-auth --authorization.development-provisioning.enabled=true --authorization.development-provisioning.action=cleanup --authorization.development-provisioning.snapshot-id=<SNAPSHOT_UUID>" \
  spring-boot:run
```

Cleanup revokes only grants whose IDs and audit events match the selected run, preserves append-only audit history and state versions, and restores catalog flags only when their row versions and dependent grants remain safe. Retain the snapshot until cleanup has completed and been independently verified.

## Automated validation

Focused tests cover organization/active/visible-ID SQL filtering; actor self, direct and transitive visibility; unrelated, inactive, cyclic, missing and malformed hierarchy paths; customer permission enforcement and self/direct/transitive target boundaries; assignment intersections; unauthenticated/administrator-without-grant denial; infrastructure failures; and exact two-permission development provisioning.

Final backend suite: `mvn -f backend/pom.xml clean test` — **126 tests total; 107 passed, 0 failed, 0 errors, 19 skipped**. The skips are 14 PostgreSQL grant integration tests, 2 Neon pre-migration/readiness tests, 2 customer-flow PostgreSQL tests, and 1 catalog-schema test. These skips do not constitute live V8 validation.

Live Neon post-migration validation and provisioning: **pending**. One guarded, read-only `inspect` run was attempted with Flyway disabled. After a non-web CORS startup issue was corrected, the Spring application started but the direct JDBC connection failed before database inspection: PostgreSQL JDBC 42.7.14 raised `PSQLException: The connection attempt failed`, nested `EOFException` during `ConnectionFactoryImpl.enableSSL` (`PGStream.receiveChar`). No candidate data was retrieved, no SQL write ran, and no permission was provisioned. Native `psql` was not attempted. No live grant IDs, state versions, or audit event IDs are claimed. Do not treat V8 readiness as validated. No V6–V8 migration was modified or applied.

## Outstanding production-policy decisions

- Decide whether production `users:read` visibility is organization-wide or hierarchy-limited.
- Decide whether administrators receive any visibility exception; this development implementation deliberately has none.
- Decide whether subordinate customer-access visibility should remain the actor-assignment intersection or use a separate administrative policy.
- Establish and validate customer-to-organization ownership before asserting complete tenant ownership from customer IDs.
- Approve production authentication/identity-provider integration and permission-administration policy in their later phases.

## Reusable authorization methods for CVPDS-1617

`PermissionAuthorizationService` already provides `requirePermission`, `requireOrganizationPermission`, `requireCurrentOrganizationPermission`, `requireCustomerPermission`, `requireSameOrganizationTarget`, `requireDirectReportTarget`, `requireManagedTarget`, `requireVisibleTarget`, and `requireManagedTargetPermission`. `UserHierarchyService.relationship` and `managesDescendant` expose published-tree relationship checks. `requireManagedTargetPermission` intentionally rejects `users:read`; permission administration must use its own authority policy, not manager or administrator roles. The phase-specific `requireCustomerAccessReadTarget` is for customer-assignment reads and is not a grant/revoke authorization helper.
