# CVPDS-1620 Phase 2D.2: User Role Management Permission Enforcement

## Implementation summary

The existing `PUT /api/v1/users/{userId}/role` operation now delegates to a
transactional PostgreSQL role-write boundary. It requires the authenticated
Marketplace user, an effective organization-scoped `users:role:update` grant,
an active same-organization direct or transitive descendant target, and an
explicitly allowed role transition. Role claims and compatibility permissions
in the session are not used to authorize the operation.

The existing request (`{"role":"user"}` or `{"role":"admin"}`) and
`DevUserSummaryResponse` response are preserved. No route, role, migration,
session DTO, direct permission grant, or frontend behavior was added. The
exact route is available only under `postgres & development-auth & !production`;
other mutation routes remain denied.

## Existing role model

The PostgreSQL `user_roles` relation is one-to-one by `userid`, which is its
primary key. The V4 role constraint permits exactly `user` and `admin`; the
role request DTO accepts those same values case-insensitively. The role table
does not define another supported value such as `sysadmin`.

The current role projections are legacy compatibility data, not effective
direct permissions:

| Stored role | Legacy session projection |
|---|---|
| `user` | `dashboard:view`, `customers:view`, `vehicles:view`, `products:view` |
| `admin` | `dashboard:view`, `customers:manage`, `vehicles:manage`, `products:view`, `users:manage` |

`IdentityService.buildSession` continues to provide these existing projections.
The development-authentication path can also issue a `ROLE_ADMIN` authority for
an administrator. Protected permission-based operations must use the direct
effective-permission resolver instead. Existing `requireAdmin` behavior used
by manager mutation remains in place and is not changed by this increment.

## Provisional development permission

This permission is proposed for controlled development and isolated tests only.
It is not approved for the production catalog and is not added to the
historical nine-key development seed or applied V6–V8 migrations.

| Code | Resource | Action | Description | Scope | Risk |
|---|---|---|---|---|---|
| `users:role:update` | `users` | `role:update` | Modify roles of authorized subordinate users. | `organization:<actor-organization-uuid>` | elevated |

The centralized scope policy recognizes only this organization scope for the
new operation. It is separate from `users:read`, customer-access permissions,
legacy `users:manage`, manager/tree modification authority, and permission
grant/revoke authority. A management relationship only bounds the target; it
does not grant the action.

The existing explicitly enabled, non-web development provisioning utility has
a narrow `provision-user-role-update` action. It provisions the exact catalog
definition and one organization-scoped direct grant with the existing recovery
snapshot and cleanup mechanism. The action was not run during this increment.
Application startup never inserts this permission or grants it.

## API-to-permission matrix

| API | Required effective permission | Target boundary | Availability |
|---|---|---|---|
| `GET /api/v1/users` | `users:read` at `organization:<actor-org>` | Existing Phase 2C visible-user policy | Existing |
| `GET /api/v1/users/{userId}/customers` | `customer-access:read` at `organization:<actor-org>` | Existing Phase 2C read policy | Existing |
| `PUT /api/v1/users/{userId}/customers` | `customer-access:update` at `organization:<actor-org>` | Existing Phase 2D.1 write policy | Development-auth only |
| `PUT /api/v1/users/{userId}/role` | `users:role:update` at `organization:<actor-org>` | Active direct/transitive descendant in the same organization and an allowed transition | Development-auth only |
| Manager, VIN, and other unmapped mutations | None enabled here | Deny by default | Denied unless separately protected |

The route matcher is exact and does not enable all `/api/v1/users/**` mutation
routes. CSRF protection, session behavior, and the request/response contracts
are unchanged. Production and unsupported profiles deny this provisional route.

## Authorization and role-transition rules

The service requires all of the following before mutation:

1. The authenticated principal resolves to an active Marketplace user. The
   actor UUID and organization come from authoritative backend user data, not
   request fields or role authorities.
2. The actor has an effective, active, unexpired, unrevoked direct
   `users:role:update` grant at the actor's own organization scope.
3. The target exists and is active, is not the actor, and belongs to the same
   organization.
4. The published management-tree snapshot identifies the target as a direct
   report or transitive descendant. Self, upward, unrelated,
   cross-organization, missing-tree, or invalid hierarchy paths are denied.
5. The current and requested roles are supported and the transition is
   explicitly allowed by the transition policy.

The transition policy is deny-by-default:

| Current role | Requested role | Result | Reason |
|---|---|---|---|
| `user` | `user` | Allowed no-op | Does not rewrite the role row |
| `admin` | `admin` | Allowed no-op | Does not rewrite the role row |
| `admin` | `user` | Allowed | Removes legacy administrator status |
| `user` | `admin` | Denied | Would confer legacy administrator behavior |
| Either supported role | Unsupported value | Denied | Not part of the role model |
| Missing or unrecognized stored role | Any change | Denied | No implicit role normalization or elevation |

Consequently, explicit permission does not allow self-promotion, administrator
promotion, an invented privileged role, permission administration, or changes
to hierarchy. Admin demotion is the only currently permitted state-changing
transition. The HTTP route remains enabled for this narrow demotion/no-op
policy; promotion remains denied. Broader role-transition policy requires
business approval and is not inferred from the write permission.

## Transaction and concurrency

One transaction encloses authorization-relevant checks, current target-role
loading, transition validation, persistence, and response construction. Before
validation, the service locks actor and target `app_user` rows in UUID order,
the target `user_roles` row when present, the organization's management-tree
head, and the actor's permission-state row. The target's current role is read
again after the locks; concurrent role updates therefore serialize before
transition validation. Missing/invalid hierarchy, permission, and transition
failures occur before role persistence.

No-op transitions do not write `user_roles`. A failed update rolls back the
transaction. The mutation does not alter `user_permission_grant`,
`user_permission_state`, `permission_audit_event`, customer assignments, or
management-tree tables. Existing persistence constraints remain authoritative.

No dedicated role-change audit mechanism was found. This operation does not
misuse `permission_audit_event`, which records direct permission grant/revoke
history. Separate role-change audit coverage is an open follow-up decision.

## Session consistency

Role-derived session/context projections and DTOs are intentionally unchanged.
A role change does not create, revoke, or replace a direct permission. The role
write boundary ignores `ROLE_ADMIN` and role-derived permission strings, and a
legacy admin authority alone cannot authorize it. Permission-based protected
operations continue to resolve direct effective grants. The existing manager
mutation `requireAdmin` check reads current backend role state rather than
trusting a stale authority.

An already authenticated session may retain a stale `ROLE_ADMIN` authority
until refreshed, but the new write path does not trust that authority. Session
refresh/invalidation expectations and frontend permission-gate behavior should
be coordinated with Johann; no session contract or frontend work is included
here.

## Authorization sequence

```mermaid
sequenceDiagram
    actor Actor
    participant Security as Spring Security
    participant Controller as PostgresAccessController
    participant Writer as UserRoleWriteService
    participant Authz as PermissionAuthorizationService
    participant DB as PostgreSQL

    Actor->>Security: PUT /api/v1/users/{id}/role + CSRF token
    Security->>Security: Require authenticated session; exact dev-auth route
    Security->>Controller: Validated UpdateUserRoleRequest
    Controller->>Writer: updateRole(target, role, principal)
    Writer->>DB: Lock actor/target, tree head, permission state
    Writer->>Authz: Require users:role:update at actor organization
    Authz->>DB: Resolve active user, grant, org, published hierarchy
    Authz-->>Writer: Authorized direct/transitive descendant
    Writer->>DB: Load current role after locks
    Writer->>Writer: Apply explicit deny-by-default transition policy
    alt Allowed transition
        Writer->>DB: Persist only if role changes
        Writer-->>Controller: Existing DevUserSummaryResponse
        Controller-->>Actor: 200 response
    else Denied permission, target, hierarchy, or transition
        Writer-->>Actor: 403; transaction leaves role unchanged
    end
```

## Examples

An authorized manager with the direct organization-scoped permission may
demote an active descendant:

```http
PUT /api/v1/users/4bbd22c3-7d64-4dfb-a9e1-7cae8c1f1200/role
Content-Type: application/json
X-XSRF-TOKEN: <csrf-token>

{"role":"user"}
```

This succeeds only if the target is currently `admin` (or is already `user`),
the principal's effective grant is valid, and the target passes same-org and
hierarchy checks.

Promotion is denied even when the actor has `users:role:update`:

```http
PUT /api/v1/users/4bbd22c3-7d64-4dfb-a9e1-7cae8c1f1200/role
Content-Type: application/json
X-XSRF-TOKEN: <csrf-token>

{"role":"admin"}
```

An unsupported request role is rejected by existing request validation. A
missing/invalid session yields 401; missing permission, unauthorized target,
or a prohibited transition yields 403. Infrastructure errors retain the
existing controlled error mapping. Other mutation endpoints remain denied.

## Automated and live-database validation

The required `mvn -f backend/pom.xml clean test` completed successfully:
161 tests run, 138 passed, zero failures, zero errors, and 23 skipped.
The skipped tests are conditional PostgreSQL/Neon integration checks requiring
the designated development database target. Focused role authorization,
transition, resolver, provisioning, endpoint, and development-isolation tests
also passed. `git diff --check` completed without errors.

Live PostgreSQL execution was not performed for this increment. The gated
PostgreSQL integration fixture validates role persistence independently from
grants within an isolated test transaction when run against the designated
development database. Live end-to-end Neon validation remains pending for
Phase 2F.

## Remaining decisions and boundaries

- Business approval is needed before permitting `user` to `admin` or any other
  privileged transition. This implementation deliberately does not enable it.
- Decide whether role changes require a dedicated append-only audit mechanism;
  permission grant/revoke auditing is not an appropriate substitute.
- Coordinate session refresh/invalidation and frontend permission projections
  with Johann without changing those contracts in this increment.
- Production catalog approval and persistent production provisioning for
  `users:role:update` are explicitly out of scope.
- Management-tree mutation enforcement, VIN enforcement, permission APIs,
  frontend permission gates, and external identity-provider integration remain
  separate increments.
