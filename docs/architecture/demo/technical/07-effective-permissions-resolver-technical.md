# Effective Permissions Resolver — Technical Flow

**Audience:** Solution architects and developers
**Purpose:** Trace the checked-out Postgres resolver implementation, from a permission check through direct-grant filtering to its exact-match result.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 38, "rankSpacing": 52}, "theme": "base"}}%%
flowchart LR
  consumer["PermissionAuthorizationService<br/>current protected endpoint consumer"]
  check["hasPermission(userId, code,<br/>scopeType, scopeId)"]
  requestValid{"Request format<br/>and scope valid?"}
  invalid["Return false<br/>without resolving"]
  resolve["resolve(UUID userId)"]
  userId{"userId present?"}
  nullError["IllegalArgumentException<br/>from resolve(null)"]
  active["IdentityService.requireUserById()<br/>active user + organization"]
  grants["PermissionGrantRepository.findDirectGrants(userId)"]
  lifecycle["Keep matching user/org grants<br/>with active definition,<br/>not revoked or expired"]
  customer{"Effective customer grants<br/>to check?"}
  assignments["IdentityService.getCustomerAccess(userId)<br/>current explicit assignments"]
  scopes["Apply scope rules:<br/>global/self stored null; self=request user;<br/>org matches; customer currently assigned"]
  build["Distinct + sorted permissions<br/>retain permission code and scope"]
  version["findStateVersion(userId)<br/>0 if no state row"]
  result["EffectivePermissionSet(userId,<br/>version, immutable permissions)"]
  exact{"Exact permission and scope<br/>match in resolved set?"}
  allow["ALLOW"]
  deny["DENY"]
  failure["Resolution error propagates<br/>not converted to empty permissions"]
  roles["No role expansion,<br/>manager inheritance<br/>or ADMIN bypass"]
  future["Future frontend contract<br/>not currently connected"]

  subgraph persistence["POSTGRESQL DATA DEPENDENCIES"]
    appUser["app_user"]
    grantRows["user_permission_grant"]
    catalog["permission_definition"]
    state["user_permission_state"]
    customerAccess["customer_access"]
  end

  consumer --> check --> requestValid
  requestValid -->|No| invalid
  requestValid -->|Yes| resolve --> userId
  userId -->|No| nullError
  userId -->|Yes| active --> grants --> lifecycle --> customer
  customer -->|Yes| assignments --> scopes
  customer -->|No| scopes
  scopes --> build --> version --> result --> exact
  exact -->|Yes| allow
  exact -->|No| deny
  allow --> consumer
  deny --> consumer

  active -. "active user + organization" .-> appUser
  grants -. "direct grant rows" .-> grantRows
  grants -. "definition existence + active flag" .-> catalog
  version -. "version read" .-> state
  assignments -. "only when customer grants exist" .-> customerAccess
  roles -. "explicitly not derived" .-> result
  result -. "future integration" .-> future
  active -. "identity/data errors" .-> failure
  grants -. "repository errors" .-> failure
  assignments -. "customer-access read errors" .-> failure
  version -. "state read errors" .-> failure

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class consumer,check,resolve,active,grants navy;
  class requestValid,userId,customer,exact amber;
  class assignments,scopes purple;
  class lifecycle,build,version,result,allow green;
  class invalid,nullError,deny,failure red;
  class appUser,grantRows,catalog,state,customerAccess,roles,future gray;

  style persistence fill:#F8FAFC,stroke:#64748B,stroke-width:2px
```

## Major architectural blocks

- **Current consumer:** `PermissionAuthorizationService` calls the `EffectivePermissionsResolver.hasPermission(...)` contract for the confirmed user-list authorization. The Postgres implementation validates the requested scope and then resolves the user's set.
- **Identity:** `resolve(UUID userId)` rejects a null ID, then calls `IdentityService.requireUserById(...)`. The identity service rejects unknown or inactive users and supplies the user's current organization.
- **Grant and state reads:** `PermissionGrantRepository.findDirectGrants(userId)` returns grant projections with definition-existence and definition-active flags. `findStateVersion(userId)` reads the separate version row, using `0` if absent.
- **Grant lifecycle:** `DirectPermissionGrant.isEffectiveAt(Instant)` retains only grants with an existing active definition, no revocation timestamp, and no expiry at or before the resolver's current clock instant. The resolver also requires the grant user and organization to match the resolved identity.
- **Scope filtering:** `global` and `self` grants require a null stored scope ID; an organization scope must parse to the current user's organization; a customer scope must match a current explicit customer assignment. Unsupported scopes are omitted. No customer lookup is made if there are no otherwise effective customer-scoped grants.
- **Resolved value and check:** valid entries become `EffectivePermission(permissionCode, scopeType, scopeId)`. The resolver deduplicates and sorts them, then builds an immutable `EffectivePermissionSet(userId, version, permissions)`. `hasPermission(...)` compares the requested permission and normalized scope to an exact set entry; it does not broaden the scope.

## Flow explanation

For a well-formed `hasPermission(...)` request, the resolver obtains the active identity and direct grants, filters grant lifecycle and user/organization boundaries, then applies the four supported scope rules. Customer access is an additional current-assignment check, not an action permission. The output preserves each grant's scope, and the authorization check returns true only for the exact requested permission-and-scope tuple.

Malformed permission requests return `false`. A direct `resolve(null)` call throws `IllegalArgumentException`. Identity and repository failures are not converted into an empty permission set; they propagate to the caller. The resolver reads grants and state version separately, so the diagram does not claim that they form one transactional snapshot.

## Requirements and illustrative scenario

- A grant `users:read` at the current organization scope can satisfy a matching organization-scoped request; another organization's UUID does not.
- `vehicles:read` at `customer/CUST-ALPHA` is included only while that explicit customer assignment remains current.
- Revoked, expired, inactive-definition, unknown-definition, mismatched-user/organization, or unsupported-scope records do not become effective permissions.
- A resolved permission does not imply a different scope, role-derived permission, management inheritance, or administrator bypass.

Examples are explanatory only; they do not represent live database contents.

## Current implementation versus intended behavior

The Postgres resolver, result models, repository reads, and unit tests are present in the checkout. The permission authorization service currently consumes the resolver for `GET /api/v1/users` and `GET /api/v1/users/{userId}/customers`. React's existing session contract remains role-derived and does not receive `EffectivePermissionSet`; a frontend permission contract is a future integration. V8 seeds active definitions with `direct_assignment_allowed = false`, so normal grant calls reject them. A separate opt-in non-web development utility can temporarily enable selected definitions for controlled test provisioning and guarded cleanup; it is not a user-facing policy or API and was not executed in this review.

The checked-out implementation is not proof of merged or deployed functionality. Migrations describe schema intent and do not establish the live database state.

## Outstanding decisions and limitations

- Define the frontend contract and permission-code mapping before client-side consumption.
- Approve which definitions become directly assignable and who may grant or revoke them.
- Establish authoritative customer-to-organization ownership; the resolver only intersects customer grants with the user's explicit assignment set.
- Vehicle/VIN/product scopes, role expansion, manager inheritance, implicit administrator access, and cascading revocation are not implemented.

## Presentation talking points

- “The resolver answers what is currently effective; the authorization service checks one requested operation and scope.”
- “Customer access and an exact customer-scoped action grant are both required.”
- “The version is returned with the permission set, while grant and version reads are separate repository calls.”
- “The current React session model still does not consume this resolved set.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [Postgres effective permissions resolver](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolver.java)
- [Direct grant lifecycle model](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/model/DirectPermissionGrant.java)
- [Effective permission models](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/model/EffectivePermission.java)
- [Permission grant repository](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionGrantRepository.java)
- [Identity service](../../../../backend/src/main/java/com/mockdashboard/backend/identity/IdentityService.java)
- [Resolver tests](../../../../backend/src/test/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolverTest.java)
- [Permission authorization service](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionAuthorizationService.java)
- [V8 catalog and scope migration](../../../../backend/src/main/resources/db/migration/V8__permission_scopes_reissue_and_development_catalog.sql)
