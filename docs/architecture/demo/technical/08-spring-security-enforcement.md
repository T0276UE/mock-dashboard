# Spring Security Authorization and Enforcement

**Audience:** Solution architects and developers
**Purpose:** Show the actual Postgres development-auth request path for the protected user-list endpoint and distinguish authentication, URL filtering, permission-aware authorization, and hierarchy-filtered enforcement.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 40, "rankSpacing": 54}, "theme": "base"}}%%
flowchart LR
  request["Incoming REST request<br/>GET /api/v1/users"]
  chain["SecurityConfig<br/>Postgres development-auth chain"]
  route{"Authenticated session<br/>and URL matcher permits?"}
  authFail["Authentication failure<br/>401"]
  defaultDeny["Other unintegrated route<br/>URL-level deny"]
  controller["PostgresAccessController.getUsers()"]
  authService["PermissionAuthorizationService<br/>explicit controller invocation"]
  actor["AuthenticatedMarketplaceUserService<br/>typed principal + active identity"]
  identity["IdentityService.requireUserById()<br/>trusted user + organization"]
  scope["Required permission<br/>users:read @ current organization"]
  resolver["PostgresEffectivePermissionsResolver<br/>direct grants + exact scope"]
  permitted{"Exact effective grant<br/>and policy checks pass?"}
  forbidden["Authorization denial<br/>403"]
  dataFailure["Authorization data failure<br/>sanitized 503"]
  visibility["UserHierarchyService.visibleUsers()<br/>current hierarchy visibility"]
  query["IdentityService.listAccessUsers(...)<br/>active org + visible user IDs"]
  response["Authorized response"]
  note["Default deny blocks routes;<br/>it is not permission-aware authorization"]
  localMethod["Method security is local-profile only;<br/>not the Postgres enforcement path"]

  request --> chain --> route
  route -->|No authenticated session| authFail
  route -->|Other unmatched business route| defaultDeny
  route -->|GET /api/v1/users allowed| controller
  controller --> authService --> actor --> identity --> scope --> resolver --> permitted
  permitted -->|Yes| visibility --> query --> response
  permitted -->|No grant or policy mismatch| forbidden
  resolver -. "tested failure path" .-> dataFailure
  chain -. "URL-layer boundary" .-> note
  chain -. "profile boundary" .-> localMethod

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class chain,controller,authService,actor,identity,resolver navy;
  class request,query,response blue;
  class route,scope,permitted amber;
  class visibility purple;
  class authFail,defaultDeny,forbidden,dataFailure red;
  class note,localMethod gray;
```

## Major architectural blocks

- **Authentication and route boundary:** `SecurityConfig.securityFilterChain(...)` requires a session for the user-list route under Postgres configuration. The internal `DevSessionController` creates a typed session only under `postgres & development-auth & !production`.
- **Controller-level authorization:** after the URL filter permits the request, `PostgresAccessController.getUsers()` explicitly invokes `PermissionAuthorizationService.requireCurrentOrganizationPermission(...)`. The permission service is not universally called by the filter chain.
- **Trusted identity and policy:** `AuthenticatedMarketplaceUserService.requireCurrentUser(...)` requires the typed development principal and resolves the active identity and organization. The policy requires `users:read` at that current organization.
- **Resolution and decision:** `PostgresEffectivePermissionsResolver` checks direct grants for the exact permission and organization scope. A missing grant or failed policy check is denied; ADMIN role does not bypass the check.
- **Enforcement after authorization:** only after permission success does the controller obtain current hierarchy-visible user IDs and call `IdentityService.listAccessUsers(...)` for active users in the authenticated organization. The management tree constrains which users appear; it does not supply the action permission.
- **Failure and default deny:** unauthenticated requests receive 401. The controller authorization service returns 403 when required policy/permission checks fail. Integration tests assert sanitized 503 for resolver data failure. Unintegrated routes are denied by URL matchers or `anyRequest().denyAll()`.

## Flow explanation

The security filter chain establishes that the request has an authenticated session and that its URL is permitted. The controller then invokes permission-aware authorization explicitly. Only after the direct organization-scoped `users:read` check succeeds does it apply management-tree visibility and query the organization-filtered user list.

Default-deny route protection prevents access to unintegrated routes, but it does not mean those routes have completed permission-aware authorization. Method security is configured only for the local profile; it is not the Postgres enforcement mechanism.

## Requirements and illustrative scenario

An authenticated development user with a matching direct `users:read` grant at their current organization can receive the filtered user-list response. An ADMIN without that direct grant is denied before the query. A caller-provided identity header cannot replace the server-side principal.

The same checkout also integrates `GET /api/v1/users/{userId}/customers`: it checks `customer-access:read` at organization scope, validates same-organization self/direct-report/transitive-descendant relationship, then returns the actor/target assignment intersection. The corresponding assignment `PUT`, role/manager mutations, VIN routes, and most other business routes remain blocked or unintegrated.

## Current implementation versus intended behavior

The protected route and controller-level authorization calls are present and covered by web-layer tests using mocked data seams. This does not verify live PostgreSQL state, migrations, deployment status, or external identity-provider integration. External Stellantis authentication, Postgres method-level authorization, and broad permission-aware endpoint coverage are not implemented.

## Outstanding decisions and limitations

- Extend permission-aware checks to each business endpoint rather than treating URL-level denial as completed authorization.
- Define and integrate production authentication and the direct-permission contract with frontend consumers.
- Maintain customer-to-organization ownership and customer-resource checks as separate policy boundaries.
- Do not infer direct permission from ADMIN role or a management relationship.

## Presentation talking points

- “The URL filter gets the request to the endpoint; the controller invokes the permission service for the business decision.”
- “An ADMIN role without `users:read` is denied.”
- “Management-tree visibility filters returned users only after action authorization.”
- “Default deny is a safe boundary, not evidence that every operation is integrated.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [SecurityFilterChain](../../../../backend/src/main/java/com/mockdashboard/backend/config/SecurityConfig.java)
- [Development session selector](../../../../backend/src/main/java/com/mockdashboard/backend/identity/DevSessionController.java)
- [Postgres user controller](../../../../backend/src/main/java/com/mockdashboard/backend/access/PostgresAccessController.java)
- [Permission authorization service](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionAuthorizationService.java)
- [Authenticated Marketplace user service](../../../../backend/src/main/java/com/mockdashboard/backend/identity/AuthenticatedMarketplaceUserService.java)
- [Hierarchy visibility service](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/UserHierarchyService.java)
- [Postgres user-list authorization tests](../../../../backend/src/test/java/com/mockdashboard/backend/access/PostgresUserListAuthorizationIntegrationTest.java)
- [Resolver tests](../../../../backend/src/test/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolverTest.java)
