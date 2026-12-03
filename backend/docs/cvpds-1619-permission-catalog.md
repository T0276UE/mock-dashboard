# CVPDS-1619 permission catalog foundation

## Status

V6 stores the permission catalog; V7 adds direct-grant, state-version, and
append-only audit persistence; V8 adds four tenant-safe scopes, expired-grant
reissue support, and the selected development seed. Flyway V1–V6 validated
against the user-designated direct Neon development target, then V7 and V8
were applied successfully. The target reported `neondb`, schema `public`, and
PostgreSQL 18.7. The exact host is intentionally omitted here. The configured
URL uses `sslmode=require` and `channel_binding=require`; no weaker SSL fallback
is used.

The V8 seed contains exactly the nine selected codes and no user or role
grants. All nine definitions are active but have
`direct_assignment_allowed = false`. This development seed is not production
approval. See [cvpds-1619-catalog-seed-decision.md](./cvpds-1619-catalog-seed-decision.md)
and the [final schema handoff](./cvpds-1619-final-schema-handoff.md) for
metadata, scope behavior, verification, and policy limitations.

## Schema and lifecycle

`V6__permission_catalog.sql` creates `permission_definition` with:

- Stable `permission_code` primary key.
- `resource_type`, `action`, and `description`.
- `is_active` catalog lifecycle flag.
- `direct_assignment_allowed` metadata for future assignment validation.
- Creation/update timestamps and nonblank/uniqueness constraints.

Add a new versioned migration for future schema changes; do not edit V1–V6
after application. `PermissionCatalogSeeder.seedApprovedDefinitions` provides
an explicit transactional initialization path; it is not an application
startup runner and is not used for this deployment. V8 is the sole controlled
seed migration for the selected development definitions.
Existing rows are never overwritten: exact matches are idempotent and any
metadata conflict fails the transaction. Retire definitions by marking them
inactive after defining how existing assignments are treated.

V7 adds:

- `user_permission_state`: lazily created per user; version starts at zero and
  advances with each grant/revoke transaction.
- `user_permission_grant`: direct grants reference the UUID user and V6
  catalog, record grantor/expiration/revocation, and support global, self,
  organization, and customer scopes. The scope ID is nullable only for
  global/self. V8's null-aware unique index prevents duplicate unrevoked
  grants while allowing multiple null-scoped permissions. Repository grant
  transactions lock the per-user state row, revoke/audit an expired matching
  grant, then insert/audit its replacement.
- `permission_audit_event`: grant/revoke events record target, actor, scope,
  organization, reason, and resulting state version. Database triggers reject
  updates, deletes, and truncation.
- Grant and revoke writes require the actor and target UUID users to belong to
  the same organization, following the Development Brief's organization
  boundary. This does not authorize the actor to grant a permission; no grant
  endpoint or delegation policy is implemented here.
- Grant and revoke persistence methods are package-private and have no
  controller/service caller. A future authorized application service must
  check actor permission, resource ownership, delegation limits, hierarchy
  scope if approved, and final permission-administrator safeguards before
  invoking them.

Customer grants intersect with existing `customer_access`, so a permission
grant cannot expand customer visibility. Organization IDs must match the
authenticated user's organization. `self` is bound to the authenticated
user's own UUID; `global` carries no resource identifier and is still limited
to that user's organization-bound grant record. Vehicle/product-specific,
inherited, and hierarchy-derived permission scopes are not implemented.

Customer IDs are text values without an organization foreign key or
organization ownership relation in the current schema. Repository writes
reject an actor and target user from different organizations, but cannot prove
that a customer scope itself belongs to that organization. Do not treat
same-organization actor/target validation as customer ownership validation.

## Existing authoritative dependencies

- UUID identity and organization: `app_user`.
- Role assignment: `user_roles` (`user` and `admin`).
- Customer assignments: `customer_access`.
- VIN/customer associations: `local_vin_access`.
- Active hierarchy: `management_tree_head.current_version` and the matching
  `management_tree_snapshot`.
- Existing read/service integration: `IdentityRepository` and
  `IdentityService`.

The legacy authorization repositories/services use a string-based user schema
and are profile-isolated from `postgres`. Do not enable them against the UUID
identity tables or treat their `user_permission`, `access_grant`, or role
mapping SQL as deployed schema.

`SessionMeResponse.effectivePermissions`, `MeContextResponse.effectivePermissions`,
`DevUserSummaryResponse.permissions`, and the matching React session fields
currently contain the compatibility role projection, not the new scoped
resolver result. `role`/`effectiveRoles` are identity/display metadata.
`IdentityRepository.permissions_json` also projects role defaults into the
legacy user-profile record, but `DbUserProfile.permissionsJson` is not read by
the current response-building code; the `IdentityService.parsePermissions`
helper has no caller. `buildSession`, `buildUserContext`, and `toUserSummary`
currently call `permissionsForRole` directly. The development session and the
legacy `AuthController` copy permission strings into Spring authorities, while
the React `UserContext` also combines role defaults with session/user
permission strings for UI behavior. PostgreSQL `SecurityConfig` does not yet
enforce permission authorities. The session, context, and summary fields are
unscoped strings, whereas the resolver returns permission code plus scope type
and ID; substituting the resolver result directly would change their response
contract. Keep these runtime fields unchanged while the catalog/scope policy is
unsettled. `PermissionCompatibilityService` provides a diagnostic comparison
only and is not an authorization source.

## Requirements-to-code status

| CVPDS-1619 area | Current implementation |
|---|---|
| Catalog schema | V6 `permission_definition`; validated on the designated development target. |
| Development catalog definitions | V8 seeds exactly the nine selected codes, active and non-assignable; no production approval implied. |
| Repeatable catalog initialization | V8 Flyway seed is the deployment mechanism; explicit transactional seeder remains available but is not invoked at startup. |
| User permission state/grants | V7 and V8 applied and validated on the designated development target. |
| Grant/revoke persistence | Implemented in `PermissionGrantRepository`; not exposed through endpoints. |
| Audit records | V7 append-only schema and transactional grant/revoke writes applied; PostgreSQL integration checks passed. |
| Effective permission resolver | Implemented and tested for active users, definitions, grant lifecycle, organization isolation, all four scopes, and customer-access intersection. No role-derived grants. |
| Identity/session alignment | A non-authoritative comparison service reports legacy role-projected strings versus direct scoped grants. Existing DTO fields and React/session flows remain unchanged until approved catalog/scope cutover. |
| Spring Security integration | Not changed. `SecurityConfig` still requires authentication on non-public APIs; permission checks are not broadly wired in the PostgreSQL profile. |
| React permissions | Existing code remains a UX hint and is not backend enforcement. |

## Proposed role and direct-grant composition

The resolver remains direct-grant-only. A future approved design may union
independently sourced baseline role permissions with explicit direct grants
only after each role-to-permission mapping and each permission's scope is
approved. Preserve the source/provenance of each result; do not convert role
defaults into direct-grant rows or infer related permissions from a grant.
Apply active-user, active-definition, expiration, revocation, organization,
and resource-scope checks to the corresponding source before combining. Decide
separately how role changes, revocations, global/self scopes, and deny
overrides behave. Until those decisions are approved, legacy session
permissions and direct resolver output are diagnostic-only and are not merged.

`PermissionCatalogSchemaTest` verifies the applied V8 catalog/schema and that
the migration created no grants or audit records. PostgreSQL integration tests
are gated by `aida.permission.database.target=designated-development`, read
`EXPECTED_NEON_TEST_HOST` from Spring configuration, verify `neondb`/`public`,
and keep automatic Flyway startup disabled. Grant lifecycle tests use
transactional, random fixtures and roll them back. The separate migration
runner additionally requires `aida.permission.apply-development-migrations=true`
and first enforces the V1–V6 history, checksum, schema, pending-migration, and
partial-object safety checks.

## Next design decisions

1. Approve production use of the nine development definitions, their resource
   scopes, and direct-assignment flags.
2. Approve or reject templates as a workflow that creates explicit grants;
   role names themselves do not authorize in this resolver.
3. Decide how vehicle/product access maps to customer scope and whether
   customer ownership needs an organization-level model.
4. Approve final permission-administrator safeguards and a controlled grant
   provisioning process.

## Spring Security handoff (CVPDS-1620)

CVPDS-1620 should inject the `EffectivePermissionsResolver` interface and call
`hasPermission(UUID, permissionCode, scopeType, scopeId)` from service methods
after resolving the authenticated UUID principal. `resolve(UUID)` is for
building the permission context; it is not a replacement for target-specific
scope checks. The current implementation checks customer capability grants
against `customer_access`. Hierarchy-derived authority remains excluded unless
approved separately.

Actual PostgreSQL-profile surfaces to review for later integration:

- `GET /api/v1/session/me` and `GET /api/v1/me/context`: return session/context;
  eventually source effective permissions from the resolver, not role defaults.
- `GET /api/v1/users`: protect user-directory reads.
- `GET /api/v1/users/{userId}/customers` and
  `PUT /api/v1/users/{userId}/customers`: protect customer assignment reads and
  mutations with the separately approved customer-access policy.
- `PUT /api/v1/users/{userId}/role` and
  `PUT /api/v1/users/{userId}/manager`: review against approved user and
  management-tree permissions; do not assume role change is a permission grant.
- `/api/v1/dev/users` and `/api/v1/dev/session`: remain explicitly development
  identity-selection flows and must not become production authentication.

The current PostgreSQL profile has no VIN HTTP controller; existing
`/api/v1/local-vin-access` routes are in the non-PostgreSQL Databricks profile
and should not be treated as Neon authorization integration points. Do not
change `SecurityConfig` or activate broad checks until the API permission
matrix and production authentication boundary are approved.

Before enabling enforcement, test 401 for missing/invalid authentication,
403 for missing permissions, active/inactive principals, matching and
mismatched customer scope, revoked/expired/inactive catalog grants, and
cross-organization and hierarchy boundaries where those policies are defined.
