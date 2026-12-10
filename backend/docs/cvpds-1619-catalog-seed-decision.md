# CVPDS-1619 catalog seed decision

## Decision

The user selected exactly nine definitions for an isolated development
baseline. V8 seeds those definitions in the designated development database;
all are active and have `direct_assignment_allowed = false`. This is not
production approval and does not authorize user or role grants. The remaining
rows below are proposals from the draft, which identifies itself as a team
review document. Risk remains descriptive and is not stored in V6.

V6 stores only `permission_code`, `resource_type`, `action`, `description`,
`is_active`, and `direct_assignment_allowed`. It does not store the draft's
`display_name` or `risk_level`; adding those fields requires agreement and a
forward migration, not editing V6.

## Proposed catalog rows

All rows below have **Pending team approval** status. `Resource` and `Risk`
are the proposal's labels; the canonical `resource_type`/`action` values and
direct-assignment flag still need to be approved.

The nine selected definitions are represented by
`ProposedDevelopmentPermissionCatalog` and seeded only by the controlled V8
Flyway migration. The `PermissionCatalogSeeder` remains an explicit,
transactional utility and is not run at startup. No role assignments or user
grants are created. Production use and direct assignment require separate
approval.

| Permission code | Resource | Action | Proposal meaning | Risk | Status |
|---|---|---|---|---|---|
| `dashboard:view` | Dashboard | view | Open marketplace dashboard | Standard | Development seed; production approval pending |
| `profile:read` | Profile | read | Read current user profile | Standard | Development seed; production approval pending |
| `profile:update` | Profile | update | Update current user preferences | Standard | Development seed; production approval pending |
| `customers:read` | Customers | read | List/read customers in assigned scope | Standard | Development seed; production approval pending |
| `customers:update` | Customers | update | Edit customer metadata in assigned scope | Elevated | Pending team approval |
| `customer-access:read` | Customer access | read | Read user/customer assignments | Standard | Development seed; production approval pending |
| `customer-access:grant` | Customer access | grant | Grant customer assignment | Critical | Pending team approval |
| `customer-access:revoke` | Customer access | revoke | Remove customer assignment | Critical | Pending team approval |
| `vehicles:read` | Vehicles | read | Read vehicles in customer scope | Standard | Development seed; production approval pending |
| `vehicles:update` | Vehicles | update | Update vehicle metadata in customer scope | Elevated | Pending team approval |
| `vehicles:upload` | Vehicles | upload | Upload/validate local VIN records | Elevated | Development seed; production approval pending |
| `vehicles:approve` | Vehicles | approve | Approve queued uploads | Critical | Pending team approval |
| `vehicles:delete` | Vehicles | delete | Remove eligible local vehicle | Critical | Pending team approval |
| `products:read` | Products | read | Read product catalog/assignments | Standard | Development seed; production approval pending |
| `products:assign` | Products | assign | Assign products to eligible records | Elevated | Pending team approval |
| `products:unassign` | Products | unassign | Remove product assignments | Elevated | Pending team approval |
| `users:read` | Users | read | Read organization users/reporting context | Standard | Development seed; production approval pending |
| `management-tree:read` | Management tree | read | Read active management tree | Standard | Pending team approval |
| `management-tree:update` | Management tree | update | Publish manager reassignment snapshot | Critical | Pending team approval |
| `permissions:read` | Permissions | read | Read catalog, grants, effective permissions | Standard | Pending team approval |
| `permissions:grant` | Permissions | grant | Grant assignable permissions | Critical | Pending team approval |
| `permissions:revoke` | Permissions | revoke | Revoke direct permission grants | Critical | Pending team approval |
| `audit-logs:read` | Audit | read | Read security/access change history | Elevated | Pending team approval |
| `access-requests:read` | Access requests | read | Read access requests | Standard | Pending team approval |
| `access-requests:approve` | Access requests | approve | Approve access request | Critical | Pending team approval |
| `access-requests:deny` | Access requests | deny | Deny access request | Elevated | Pending team approval |

`users:update` appeared crossed out in the Wednesday discussion and is
intentionally excluded from this candidate catalog. It must not be added
without renewed approval.

## Existing keys and mismatches

The repository currently uses the following keys in PostgreSQL role projection,
legacy authorization code, React routes/defaults, and sample data:

| Existing key | Existing use | Draft comparison |
|---|---|---|
| `dashboard:view` | Dashboard route and user/admin defaults | Exact key match |
| `customers:view` | Customer route, legacy grants, user defaults | Draft proposes `customers:read`; no equivalence approved |
| `customers:manage` | Admin defaults and legacy delegation | Draft splits capabilities into `customers:update` and customer-access operations; no equivalence approved |
| `vehicles:view` | Vehicle route and user defaults | Draft proposes `vehicles:read`; no equivalence approved |
| `vehicles:manage` | Admin defaults and legacy authorization | Draft splits into read/update/upload/approve/delete; no equivalence approved |
| `products:view` | Product route and defaults | Draft proposes `products:read`; no equivalence approved |
| `users:manage` | User-management route and legacy admin checks | Draft proposes `users:read`/`users:update` plus permission administration; no equivalence approved |

The `sysadmin` role remains in some legacy/local and React fixtures. It is not a
permission code and is not an approved bootstrap identity or authorization
bypass. The PostgreSQL role constraint currently permits only `user` and
`admin`.

## Compatibility matrix

The proposed key column is a candidate mapping only; no mapping is treated as
equivalent without explicit approval.

| Existing key | Proposed candidate | Relevant operations/surfaces | Migration impact | Decision |
|---|---|---|---|---|
| `customers:view` | `customers:read` | Customer UI route; legacy scoped customer-view grants; PostgreSQL currently exposes customer assignments at `GET /api/v1/users/{userId}/customers`, not a customer-detail API | No automatic rename; catalog rows/grants need a reviewed dual-key or conversion plan | Pending approval; not equivalent yet |
| `customers:manage` | `customers:update`; possibly customer-access actions | PostgreSQL `PUT /api/v1/users/{userId}/customers`; local legacy grant/delegation paths | One broad key cannot be mechanically split into multiple capabilities | Pending operation-by-operation mapping |
| `vehicles:view` | `vehicles:read` | React vehicle feature; local Databricks `GET /api/v1/local-vin-access` | PostgreSQL profile has no VIN HTTP controller; keep legacy behavior until API/profile migration is planned | Pending approval |
| `vehicles:manage` | `vehicles:update`, `vehicles:upload`, `vehicles:approve`, `vehicles:delete` | Local VIN upload and vehicle operations | Broad legacy authority spans different actions; no safe one-to-one conversion | Pending operation-by-operation mapping |
| `products:view` | `products:read` | React product route; no corresponding product API found in current backend controllers | No backend grant conversion until product API scope is defined | Candidate only; pending approval |
| `users:manage` | `users:read`, potentially user/management/customer-access actions | PostgreSQL `GET /api/v1/users`, `PUT /api/v1/users/{userId}/role`, `PUT /api/v1/users/{userId}/manager`, and customer-assignment endpoints | `users:update` is struck through; manager changes are a separate management-tree action and assignment mutations need their own keys | Pending split; do not map to role |
| `dashboard:view` | `dashboard:view` | React dashboard; no dashboard API currently mapped | Exact key match; V8 represents global scope, but production policy remains unapproved | Key match; production scope approval required |

## Scope gap and migration recommendation

V8 extends the grant and audit constraints to `global`, `self`,
`organization`, and `customer`. Global/self rows use a null `scope_id`;
organization/customer rows require a nonblank value, with organization IDs
validated as UUIDs. The resolver binds organization scope to the authenticated
user's organization and customer scope to that user's existing
`customer_access` assignments. The four scope forms are implemented, but
production scope policy and direct assignment remain subject to business
approval. Customer IDs still have no independent organization-owner relation.

The current resolver excludes inactive catalog definitions. Changing
`direct_assignment_allowed` to false prevents new grants through the
repository, but does not invalidate already stored grants; whether that field
is a lifecycle revocation control remains a policy decision. Inactive catalog
definitions do invalidate existing grants immediately on subsequent resolver
reads.

## Bootstrap and templates

The draft suggests a development principal with `permissions:read`,
`permissions:grant`, and `permissions:revoke`, and suggests Marketplace viewer,
vehicle operator, customer steward, access administrator, and organization
administrator templates. These are **candidates only**, not approvals. No
principal is selected, no bootstrap grant is seeded, and no role automatically
grants permissions.

## Remaining approval

1. Approve production use of the nine development definitions, their scope
   policies, and direct-assignment flags.
2. Decide whether existing `:view`/`:manage` keys need a compatibility period
   or explicit migration mapping.
3. Decide whether draft risk/display-name metadata should be added in a future
   catalog migration; V6 does not store it.
4. Approve or reject templates and identify any development-only bootstrap
   process separately from production administration.
