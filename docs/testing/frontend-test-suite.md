# Frontend release test suite

This suite protects the authorization boundary used by the internal release.
Frontend checks improve the user experience, but Spring Security remains the
authority for every API operation.

## Test layers

### Unit tests

- `authorizationPolicy.test.ts` exercises the canonical
  `can(user, action, resource)` policy for profiles, customers, vehicles, and
  management hierarchy updates. It covers exact grants, customer scope,
  hierarchy relationships, self-edit prevention, unsupported actions, and
  unauthenticated access.
- `useMarketplaceAuthorization.test.tsx` verifies that the React hook fails
  closed before a session exists and combines grants with resource scope.
- `routePermissions.test.ts` checks exact route permissions, public/protected
  defaults, and unique route definitions.
- `rolePermissions.test.js` protects the management-page adapters while older
  components are migrated to the central policy.
- `managementHierarchyStates.test.tsx` checks pending, failure/fallback, and
  unauthenticated hierarchy states.

### Route integration tests

`routes.test.tsx` runs the declared route catalog as a table. Every route is
tested once with all required grants and once without them. It also checks
navigation visibility, in-app navigation, customer-detail scope, and loading
behavior. Page bodies are replaced with small test doubles so failures point
to route wiring rather than unrelated page behavior.

### Smoke tests

`app.smoke.test.tsx` renders the real application shell and representative
dashboard/customer pages with a deterministic internal session. It verifies
the production-facing component composition without requiring Neon,
Databricks, Spring, or OAuth.

These are intentionally not full end-to-end tests. Once OAuth is integrated,
add browser tests for login, callback/refresh, logout, expired sessions, denied
API responses, and a successful profile/customer/vehicle workflow against a
disposable test environment.

## Commands

```bash
npm run test:unit
npm run test:integration
npm run test:smoke
npm run test:coverage
npm run lint
npm run build
```

Coverage is enforced at 90% for lines, functions, and statements, and 85% for
branches across the central authorization and navigation modules. New policy
logic must add tests rather than lowering the thresholds.

## Continuous integration

`.github/workflows/frontend-ci.yml` runs locked dependency installation,
linting, the coverage gate, and a production build on relevant pull requests
and pushes to `main`. It uses no deployment secrets. Backend-integrated smoke
tests should be a separate protected job so untrusted pull requests cannot
read credentials.

## Next release tests

1. Add API contract tests for effective grants scoped by customer and action.
2. Add error-boundary coverage for session bootstrap timeouts and malformed
   session responses.
3. Add browser-level keyboard and accessibility scans for protected routes,
   dialogs, tables, and management-tree controls.
4. Add OAuth end-to-end tests with a non-production identity tenant.
5. Add a backend-for-frontend smoke job covering CSRF, session bootstrap,
   hierarchy retrieval, and one authorized and denied request per domain.
