# CVPDS-1620 Phase 1: Direct-Permission Authorization

## Status and request flow

`GET /api/v1/users` is the first PostgreSQL endpoint enforced by direct
permissions. The request principal is a typed internal UUID. Its current
principal type is accepted only for development authentication; the
development session selector creates it only when both `postgres` and
`development-auth` are active and `production` is absent. The PostgreSQL
profile by itself does not enable that selector.

The request flow is:

1. Spring Security loads the session authentication.
2. `AuthenticatedMarketplaceUserService` rejects anonymous, string/untyped,
   development-origin-outside-development, unknown, and inactive identities,
   then resolves the active `app_user` and organization.
3. `PermissionAuthorizationService` asks the existing
   `EffectivePermissionsResolver` for `users:read` at the caller's
   `organization` scope.
4. `IdentityService.listAccessUsers(organizationId)` calls an
   organization-filtered repository query. The organization is derived from
   the authenticated user, never from request data.

Roles and legacy permission authorities are not consulted by the direct
permission check. Resolver/database exceptions are not converted to a grant;
data-access failures return 503. Missing/invalid authentication returns 401,
and an authenticated caller without the grant receives 403.

The user-list rule is provisional development policy only. The nine existing
catalog definitions remain unchanged and non-assignable; this work neither
enables catalog flags nor provisions persistent grants. Hierarchy-specific
user visibility remains subject to team agreement.

## PostgreSQL API matrix

| Method and path | Phase 1 behavior | Permission and scope | Data boundary / follow-up |
|---|---|---|---|
| `GET /api/v1/users` | Enforced | `users:read`, caller organization | SQL filters active users by caller organization. Provisional policy; management-tree visibility is unresolved. |
| `GET /api/v1/session/me` | Authenticated only; legacy response unchanged | None | Self-session projection, not a protected business operation. Permission/session contract cutover is not part of Phase 1. |
| `GET /api/v1/me/context` | Development-auth profile only; authenticated | None | Existing context response remains legacy-derived. Decide the direct-permission contract before cutover. |
| `GET /api/v1/users/{userId}/customers` | Denied | Not approved | Requires customer scope and management policy. |
| `PUT /api/v1/users/{userId}/customers` | Denied | Not approved | Requires customer scope, hierarchy, and grant administration policy. |
| `PUT /api/v1/users/{userId}/role` | Denied | Not approved | Legacy role mutation is not authorization for direct-permission operations. |
| `PUT /api/v1/users/{userId}/manager` | Denied | Not approved | Requires approved hierarchy-management policy. |
| `GET/POST /api/v1/local-vin-access` | Denied | Not approved | Requires customer/resource ownership and upload policy. |
| `GET/POST /api/v1/customer-access/{userId}` | Local-only legacy surface; unavailable in PostgreSQL mode | Not approved | Reassess when backend ownership and customer-access policy are agreed. |
| `/api/v1/users/authorization/**` | Local-only administration surface; unavailable in PostgreSQL mode | CVPDS-1617 ownership | Administration API/UI work belongs to the other team member. |
| `/api/v1/dev/**` identity selection | Only `postgres & development-auth & !production` | Development-only | Never a production authenticator. Mutation requires CSRF. |

Unmapped PostgreSQL API routes default to deny. The PostgreSQL session selector
does not exist in default, `postgres`-only, or production profile combinations.
No external identity provider or production authentication mechanism is
implemented in this phase; production business API access remains unavailable.

## CSRF and React integration

Session-based mutations now require CSRF. A browser should first request
`GET /api/v1/security/csrf`, retain the `XSRF-TOKEN` cookie, then send the
returned token using the returned header name (currently `X-XSRF-TOKEN`) on
each mutation. The existing session DTO is unchanged. For cross-origin React
requests, Johann must use credentialed requests and coordinate an explicit
allow-listed CORS configuration; this change does not broaden CORS policy.

## Tests and fixture constraints

The Spring MVC integration tests exercise the real `/api/v1/users` controller,
security chain, principal validation, permission service, and response path.
They mock identity/resolver database seams. A repository query test asserts
that organization filtering occurs in SQL, and resolver tests cover expiration
and revocation behavior. No persistent database fixture or Neon catalog/grant
change was made.

The workspace has no running disposable PostgreSQL instance. Therefore this
phase did not run an end-to-end request against a live PostgreSQL server. Do
not infer that the SQL integration or live grant lookup has been validated by
the MockMvc tests. For future live API tests, use a disposable database or an
explicitly gated synchronous MockMvc test with fixtures in the same
transaction; do not use a separately running HTTP server and assume test
rollback will clean up its writes.

## Ownership and Phase 2

CVPDS-1619's resolver, grant lifecycle, catalog, and schema remain the source
of truth. Phase 1 adds a reusable authorization boundary and protects only
the organization-scoped user list. No permission administration API/UI or
frontend permission gate was added.

Phase 2 requires approved keys/scopes for customer-access reads and writes,
role/manager administration, VIN reads/uploads, and any other business APIs;
resource ownership and management hierarchy rules; filtered list behavior;
and security tests against controlled assignable definitions/grants in a
disposable PostgreSQL environment. The team must also agree whether and when
to replace role-derived session/context response fields. Until a verified
authentication provider and the remaining policies exist, do not treat this
increment as production-ready.
