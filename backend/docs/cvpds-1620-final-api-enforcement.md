# CVPDS-1620 Final Resource-Level API Permission Enforcement

## Status and implementation summary

This increment completes manager-update enforcement and customer-scoped VIN
read/upload enforcement for the existing PostgreSQL operations. The permission
resolver, authenticated Marketplace principal, permission-state lifecycle,
customer assignments, hierarchy service, and append-only hierarchy snapshot
publisher remain the authoritative sources. No permission-administration API,
frontend gate, session/context contract, migration, or direct grant was added.

The manager route no longer calls the legacy role-only mutation path. Its
replacement requires `users:manager:update` at the actor's organization scope,
an active same-organization descendant target, an actor-or-descendant proposed
manager, a complete valid current hierarchy, and an unchanged actor descendant
set after the proposed change.

VIN reads require customer-scoped `vehicles:read` and filter in the SQL query by
the intersection of effective customer grants, current actor assignments, and
the controlled development customer catalog. Uploads require
customer-scoped `vehicles:upload` for every proposed and persisted customer
association, validate the entire batch before writes, and take transaction
locks before authorization and upsert.

The newly enabled operations are available only in the PostgreSQL
`development-auth` configuration and are excluded from production. Existing
CSRF enforcement and authenticated Marketplace principal requirements remain
in place. Provisional development definitions are not production policy.

## API-to-permission matrix

| Method and path | Required permission | Resource scope and additional boundary | Current status |
|---|---|---|---|
| `GET /api/v1/users` | `users:read` | `organization:<actor-organization-uuid>`; active actor and hierarchy-visible active users, filtered at the repository boundary | Enforced (Phase 2C) |
| `GET /api/v1/session/me` | No business permission | Authenticated active Marketplace user; legacy session projection is retained | Authenticated; DTO unchanged |
| `GET /api/v1/me/context` | No business permission | Existing development-auth behavior and legacy context projection | Development-auth only; DTO unchanged |
| `GET /api/v1/users/{userId}/customers` | `customer-access:read` | Actor organization; self or active same-org direct/transitive descendant; subordinate assignments intersected with actor assignments | Enforced (Phase 2C) |
| `PUT /api/v1/users/{userId}/customers` | `customer-access:update` | Actor organization; active same-org direct/transitive descendant; every changed assignment must be in the actor's current customer assignments | Enforced (Phase 2D.1) |
| `PUT /api/v1/users/{userId}/role` | `users:role:update` | Actor organization; active direct/transitive descendant; no-op or administrator demotion only | Enforced (Phase 2D.2) |
| `PUT /api/v1/users/{userId}/manager` | `users:manager:update` | Actor organization; target is an active direct/transitive descendant; proposed manager is the actor or an active descendant; actor's resulting descendant set must be unchanged | Enforced in this increment |
| `GET /api/v1/local-vin-access` | `vehicles:read` | Customer scope; current assignment intersection and controlled customer catalog; optional `customerId` must independently pass the same check | Enforced in this increment |
| `POST /api/v1/local-vin-access` | `vehicles:upload` | Customer scope for every new and existing customer association; current assignment and customer catalog checks | Enforced in this increment |
| `/api/v1/users/authorization/**` | None in this increment | Permission administration belongs to CVPDS-1617; no HTTP administration route is exposed | Denied |
| Legacy `/api/v1/customer-access/**`, role-derived permissions, and other unmapped PostgreSQL routes | None | No new grants or role/admin bypasses are inferred | Denied or local-profile-only |

`users:read`, assignment, role, and manager permissions are organization-scoped.
Vehicle permissions are customer-scoped only. A global permission does not
authorize a customer resource. Roles and the role-derived session/context
permission strings remain display/compatibility data and are not authorization
inputs. Administrator status is not a bypass.

## Organization, hierarchy, and customer-scope policy

- The actor is loaded from the authenticated `MarketplaceUserPrincipal` and
  revalidated as an active `app_user`. Actor ID and organization never come
  from request fields, headers, frontend permissions, or roles.
- Organization-scoped actions require an effective grant for the actor's own
  organization. Targets must independently be active and in that organization.
- Management relationships bound which user resource can be changed; they do
  not grant action permission or permission-granting authority.
- Customer-scoped actions require both an effective customer-scoped permission
  and a current `customer_access` assignment for each customer. Assignment
  alone is not action permission.
- Customer assignments do not prove that a customer belongs to an organization.
  Until a production customer-ownership relation exists, VIN authorization
  additionally uses the existing controlled `CustomerCatalog`. This is a
  provisional development restriction, not a production ownership claim.
- Existing customer permission resolution excludes inactive, expired, revoked,
  wrong-organization, and wrong-scope grants. Customer assignments are checked
  independently and are not inherited from managers.

## Manager-update authorization rules

`PUT /api/v1/users/{userId}/manager` retains its existing UUID
`managerUserId` request and `DevUserSummaryResponse` response. It is
development-auth-only and requires all of the following:

1. Active authenticated actor and effective
   `users:manager:update` at `organization:<actor-organization-uuid>`.
2. Active same-organization target that is currently a direct or transitive
   descendant of the actor.
3. Non-null proposed manager that is active and in the same organization, and
   is either the actor or a current active descendant of the actor.
4. A complete current tree containing exactly the active organization users,
   with all manager references in that set and no cycles.
5. A valid proposed tree and an unchanged set of active users managed by the
   actor before and after the change.

The last rule prevents a subtree from being transferred outside the actor's
authorized boundary or unrelated users from becoming newly manageable. It is
intentionally conservative: it also denies a change whenever the full active
tree is incomplete or invalid.

Self-management changes by the actor, self-referencing edges, inactive or
cross-organization users, upward/unrelated targets, unrelated proposed
managers, cycles, unauthorized subtree transfers, and any authority-expanding
result are denied. A null manager (root creation/removal) is denied because no
approved policy exists. Administrator role alone cannot authorize an update.
The operation does not alter grants or customer assignments.

## VIN read and upload rules

### Read: `GET /api/v1/local-vin-access`

For an omitted `customerId`, the backend derives allowed customer IDs from
effective `vehicles:read` customer grants intersected with current assignments
and `CustomerCatalog`, then supplies those IDs to the repository. The SQL query
always contains a `customer_id IN (...)` predicate; VIN filtering and limit
application occur alongside that customer predicate. An explicit customer
filter is normalized, validated against the catalog, and independently
authorized before querying. No allowed customer permission returns 403; a
permitted customer with no matching VIN rows returns an empty list.

### Upload: `POST /api/v1/local-vin-access`

The existing DTO, validation, normalization, upsert workflow, and response are
preserved. The uploader ID is replaced with the UUID from the authenticated
Marketplace principal. Every proposed customer requires `vehicles:upload` and a
current assignment. Before an upsert, matching persisted vehicle rows are
inspected under lock; each existing customer association also requires
`vehicles:upload` and a current assignment. Unknown catalog customers and
duplicate vehicle IDs reject the complete request before persistence. Mixed
authorized/unauthorized batches and unauthorized existing-record overwrites
are rejected without writing any records or disclosing the unauthorized
association.

Read grants do not authorize uploads. Admin role does not bypass the upload
permission. Database failures propagate through the transaction and roll back
the batch; the write is not reported as successful.

## Transaction and concurrency guarantees

### Management hierarchy

The manager writer holds one transaction through identity checks, permission
revalidation, complete current/proposed hierarchy validation, snapshot
publication, and response construction. It locks the actor, target, and
proposed manager `app_user` rows in UUID order, takes an exclusive lock on the
existing organization `management_tree_head`, then takes a shared lock on the
actor's existing permission-state row. After locks, it re-reads current
identity, hierarchy, and permission state.

The exclusive head lock serializes competing hierarchy writers. Publication
uses the existing `publish_management_tree_snapshot` function with the
observed expected version. The function appends a new snapshot and advances the
head atomically; historical snapshots are preserved. A failure rolls back the
whole transaction.

This uses the established lock order from Phases 2D.1 and 2D.2:
user rows in UUID order, management-tree head, permission state. Existing
customer-assignment and role writers hold a shared head lock; manager writes
take the exclusive head lock without a lock upgrade. No authorization branch
adds or removes a grant or assignment.

### VIN reads and uploads

Reads authorize from backend state and constrain the repository query by the
authorized customer set. Uploads run in a transaction, lock the actor row
(which serializes against the existing customer-assignment writer), lock the
actor's permission state, and re-check every proposed customer permission.
Vehicle IDs are then locked in sorted order with transaction-scoped PostgreSQL
advisory locks; existing rows are selected `FOR UPDATE`, and both existing and
proposed customer scopes are authorized before the existing batch upsert runs.
All authorization and validation completes before the first write.

These guarantees apply to the application API path. Out-of-band database
writers must follow equivalent locking and authorization rules.

## Provisional development permission definitions

| Code | Resource | Action | Scope | Risk | Provisioning |
|---|---|---|---|---|---|
| `users:manager:update` | `users` | `manager:update` | `organization:<actor-organization-uuid>` | Elevated | New opt-in `provision-user-manager-update` action in existing guarded non-web utility |
| `vehicles:read` | `vehicles` | `read` | `customer:<customer-id>` | Standard | Existing controlled development provisioning action |
| `vehicles:upload` | `vehicles` | `upload` | `customer:<customer-id>` | Elevated | Existing controlled development provisioning action |

The manager-update definition is provisional, dynamically inserted only by the
existing development provisioning utility when explicitly requested. Vehicle
definitions remain among the existing nine catalog keys; this increment does
not change the nine-key seed. No permission is granted at normal application
startup. The runner remains restricted to `postgres & development-auth &
!production`, explicit provisioning opt-in, non-web execution, designated
direct Neon test-target verification, recovery snapshots, and existing grant
state-version/audit lifecycle. Cleanup retains grant audit history and restores
the original assignment flags. No public permission-administration API was
added. Live provisioning is deferred to Phase 2F.

No Flyway migrations V6–V8 were modified.

## API examples

Examples assume the existing development-auth session cookie. Mutations also
require the CSRF cookie and token returned by `GET /api/v1/security/csrf`.

Authorized hierarchy change, when the organization-scoped permission exists:

```http
PUT /api/v1/users/<DESCENDANT_UUID>/manager
Content-Type: application/json
X-XSRF-TOKEN: <csrf-token>

{"managerUserId":"<ACTOR_OR_DESCENDANT_UUID>"}
```

An unfiltered VIN read applies the backend-derived customer set:

```http
GET /api/v1/local-vin-access?vin=1HGCM82633A764219&limit=100
Cookie: JSESSIONID=<session>
```

An authorized upload retains the existing request shape; any supplied uploader
identity is ignored:

```http
POST /api/v1/local-vin-access
Content-Type: application/json
X-XSRF-TOKEN: <csrf-token>

{
  "records": [{
    "vehicleId": "LV-NEW-1",
    "customerId": "CUST-000124",
    "vin": "1HGCM82633A764219",
    "uploaderUserId": "ignored"
  }]
}
```

Missing/expired/revoked permission, wrong scope, unauthorized customer,
administrator without explicit permission, or an unauthorized hierarchy target
returns 403. An invalid UUID, invalid request, unknown catalog customer, or
duplicate vehicle ID returns 400. A missing/invalid authenticated Marketplace
session returns 401. Stale/invalid current hierarchy state returns a denied
response; database/infrastructure errors use the existing controlled error
mapping and never become success-shaped responses.

Examples of denied operations:

```http
PUT /api/v1/users/<DESCENDANT_UUID>/manager
{"managerUserId":null}
```

```http
POST /api/v1/local-vin-access
{"records":[
  {"vehicleId":"LV-1","customerId":"CUST-000124","vin":"1HGCM82633A764219"},
  {"vehicleId":"LV-2","customerId":"CUST-000208","vin":"1FTFW1E50NFA55217"}
]}
```

The manager-removal operation is denied without an approved policy. The mixed
upload is rejected in full if either customer lacks `vehicles:upload` or a
current assignment.

## Consolidated authorization flow

```mermaid
flowchart TD
    A[HTTP request] --> B{Exact route enabled in postgres development-auth and not production?}
    B -- No --> X[Deny by default]
    B -- Yes --> C{Authenticated active Marketplace principal and valid CSRF for mutation?}
    C -- No --> Y[401 or CSRF 403]
    C -- Yes --> D{Operation}
    D -->|Manager PUT| E[Lock actor, target, proposed manager in UUID order]
    E --> F[Lock management_tree_head FOR UPDATE]
    F --> G[Lock actor permission state]
    G --> H{users:manager:update at actor organization?}
    H -- No --> Z[403; no snapshot change]
    H -- Yes --> I[Validate active same-org descendants and complete current tree]
    I --> J[Validate proposed tree and unchanged actor descendant set]
    J --> K[Append versioned snapshot through existing publisher]
    K --> L[Commit; preserve prior snapshots]
    D -->|VIN GET| M[Resolve vehicles:read customer grants]
    M --> N[Intersect current assignments and controlled customer catalog]
    N --> O{Any applicable scope and requested filter authorized?}
    O -- No --> Z
    O -- Yes --> P[Repository query filtered by authorized customer IDs]
    D -->|VIN POST| Q[Normalize and validate complete batch]
    Q --> R[Lock actor assignment row and permission state]
    R --> S[Require vehicles:upload for every proposed customer]
    S --> T[Lock vehicle IDs; inspect existing associations FOR UPDATE]
    T --> U[Require vehicles:upload for existing customer associations]
    U --> V[Batch upsert in same transaction]
    V --> W[Commit; failure rolls back whole batch]
```

## Automated and live-database validation

`mvn -f backend/pom.xml clean test` completed successfully: **182 tests total,
159 passed, 0 failures, 0 errors, and 23 skipped**. The skipped tests are
environment-gated PostgreSQL/Neon integration checks; they were not treated as
live database validation. Focused tests cover manager hierarchy boundaries,
permission scope, transaction lock order, VIN customer-filter SQL, authorized
and unauthorized reads, a competing-writer lock-boundary test plus the
exclusive-head SQL contract, assignment removal, authorized and mixed uploads,
unauthorized existing VIN overwrite, principal-derived uploader identity,
failure propagation, CSRF, and development-profile isolation. Shared resolver
tests cover active, expired, and revoked grant behavior. The concurrency test
validates service ordering against the exclusive lock boundary; it is not a
substitute for the gated PostgreSQL concurrency check in Phase 2F.

Live Neon provisioning and end-to-end database validation were **not performed
in this increment**. No live grants, assignments, catalog flags, or snapshots
were changed. Consolidated live database and acceptance-criteria verification
remain Phase 2F work.

## Remaining policy decisions and dependencies

- **Production customer ownership:** `customer_access` has no customer-to-
  organization ownership relation. Production must establish an authoritative
  ownership source before replacing the controlled development catalog or
  claiming tenant isolation for customer IDs.
- **Manager policy:** `users:manager:update` and the bounded descendant-set
  policy are provisional development behavior. Business owners must approve
  production manager-change and root/manager-removal policy. Root changes and
  removal remain denied here.
- **VIN semantics:** Confirm production approval for customer-scoped vehicle
  grants and clarify whether `pendingCustomerId` has independent resource
  authorization semantics. Current enforcement authorizes the persisted
  `customer_id` association and proposed `customerId`.
- **Authentication/session:** Production identity-provider integration and
  production permission provisioning are not implemented. Role-derived
  session/context permission fields remain unchanged and must not be used by
  protected services.
- **CVPDS-1617:** Permission-administration APIs, delegation limits, and
  permission-granting authority remain owned by CVPDS-1617. Manager
  relationships and administrator role do not imply grant authority.
- **CVPDS-1618:** Customer-assignment integration must preserve the separate
  assignment/action-permission checks and resolve customer ownership. No
  customer-to-organization proof is inferred here.
- **Phase 2F readiness:** This code increment is ready for consolidated,
  gated live-database validation and acceptance-criteria verification. It is
  not production authorization approval; proceed to Phase 2F only with the
  designated test target and confirm policy decisions before production
  enablement. The dedicated refactoring exercise remains separate.
