# AIDA Marketplace Permissions Engine — Resolution, Authorization and Enforcement

**Audience:** Solution architects and developers
**Purpose:** Show the implemented Postgres user-list request path, its data dependencies, reusable but not universally integrated services, and future frontend boundary.

> **Checkout status:** Application and test files currently have uncommitted changes affecting the protected user-list and managed customer-assignment reads. The current controller, security chain, authorization service, hierarchy, identity code, and related tests were reviewed and are reflected here. This documents the checked-out working tree only; it does not claim that these changes are merged, deployed, or backed by a verified live database.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 44, "rankSpacing": 56, "wrappingWidth": 230}, "theme": "base"}}%%
flowchart LR
  subgraph frontend["FRONTEND"]
    direction LR
    react["React Marketplace"]
    context["UserContext<br/>legacy session permissions"]
    nav["Client navigation<br/>and action visibility"]
    rest["Protected REST request<br/>GET /api/v1/users"]
    future["Future effective-permission<br/>consumption — not wired"]
    context --> nav --> rest
    future -.-> context
  end

  subgraph security["AUTHENTICATION AND URL ENFORCEMENT"]
    direction LR
    dev["DevSessionController<br/>development selector"]
    principal["MarketplaceUserPrincipal<br/>typed internal UUID"]
    chain["SecurityConfig<br/>SecurityFilterChain"]
    session{"Authenticated session<br/>and route allowed?"}
    authfail["Authentication failure<br/>401"]
    routeblock["Other business routes<br/>URL-level deny"]
    dev -. "creates development session" .-> principal
    principal -. "session authentication" .-> chain
    chain --> session
    session -->|No session| authfail
    session -->|Unintegrated route| routeblock
  end

  subgraph authorization["IMPLEMENTED GET /api/v1/users AUTHORIZATION"]
    direction LR
    controller["PostgresAccessController<br/>getUsers()"]
    service["PermissionAuthorizationService<br/>explicit controller call"]
    identityGate["AuthenticatedMarketplaceUserService<br/>requireCurrentUser(authentication)"]
    identity["IdentityService<br/>active user + organization"]
    policy["Required permission<br/>users:read @ organization"]
    decision{"Exact effective grant<br/>for caller organization?"}
    allowed["ALLOW"]
    denied["DENY<br/>403"]
    controller -->|"invoke authorization"| service
    service --> identityGate --> identity --> policy
    policy --> decision
    decision -->|Yes| allowed
    decision -->|No| denied
  end

  subgraph enforcement["AUTHORIZED BUSINESS QUERY"]
    direction LR
    visible["PermissionAuthorizationService.visibleUsers(caller)<br/>management-tree-visible IDs"]
    hierarchy["UserHierarchyService.visibleUsers()<br/>current hierarchy"]
    query["IdentityService.listAccessUsers(orgId, IDs, managerByUser)<br/>active users, organization-filtered"]
    response["Authorized user-list response"]
    visible --> hierarchy --> query --> response
  end
  subgraph resolver["DIRECT PERMISSION RESOLUTION"]
    direction LR
    resolverClass["PostgresEffectivePermissionsResolver<br/>hasPermission() / resolve(UUID userId)"]
    repo["PermissionGrantRepository<br/>findDirectGrants(userId)"]
    models["PermissionDefinition<br/>DirectPermissionGrant<br/>EffectivePermission<br/>EffectivePermissionSet"]
    result["Exact permission + scope<br/>versioned effective set"]
    resolverClass --> repo --> models --> result
  end

  subgraph postgres["POSTGRESQL — MIGRATION-DEFINED STRUCTURES"]
    direction TB
    identityData["Identity and organization<br/>organization · app_user · external_identity"]
    rolesData["Role classification<br/>user_roles"]
    customerData["Customer assignments<br/>customer_access"]
    vinData["Local VIN records<br/>local_vin_access"]
    hierarchyData["Management tree<br/>management_tree_head · management_tree_snapshot (JSONB)"]
    catalogData["Permission definitions<br/>permission_definition"]
    grantData["Direct permission grants<br/>user_permission_grant"]
    stateAuditData["Permission state and audit<br/>user_permission_state · permission_audit_event"]
  end

  futureIdp["Stellantis identity provider<br/>future integration only"]
  decisionFailure["Resolver/data failure<br/>503 sanitized"]
  defaultDeny["Default-deny route block<br/>not permission-aware authorization"]
  localMethod["Method security is local-profile only<br/>not the Postgres enforcement path"]

  rest --> chain
  futureIdp -. "not connected in current checkout" .-> chain
  session -->|Allowed GET /api/v1/users| controller
  service -->|"hasPermission(userId, code, scope, id)"| resolverClass
  resolverClass -->|"IdentityService.requireUserById()"| identity
  result -->|"exact scope match"| decision
  allowed --> visible
  hierarchy -. "current manager tree" .-> hierarchyData
  query -. "organization-filtered query" .-> identityData
  identity -. "active user + organization" .-> identityData
  identity -. "legacy role projection" .-> rolesData
  repo -. "grant rows" .-> grantData
  repo -. "definition activity" .-> catalogData
  repo -. "version read; writes append audit events" .-> stateAuditData
  resolverClass -. "customer scope only: current assignment" .-> customerData
  resolverClass -. "resolver exception" .-> decisionFailure
  session -. "URL-layer boundary" .-> defaultDeny
  chain -. "profile boundary" .-> localMethod

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class react,context,nav,rest,query,response blue;
  class future,futureIdp,defaultDeny,localMethod gray;
  class dev,principal,chain,session,policy amber;
  class controller,service,identityGate,identity,resolverClass,repo,hierarchy navy;
  class models,result,allowed green;
  class decision amber;
  class visible purple;
  class denied,authfail,routeblock,decisionFailure red;
  class identityData,rolesData,vinData,catalogData,grantData,stateAuditData gray;
  class customerData,hierarchyData purple;

  style frontend fill:#F8FAFC,stroke:#4777A8,stroke-width:2px
  style security fill:#FFFBEB,stroke:#C58B2A,stroke-width:2px
  style authorization fill:#EFF6FF,stroke:#173C65,stroke-width:2px
  style enforcement fill:#EFF6FF,stroke:#4777A8,stroke-width:2px
  style resolver fill:#F0FDF4,stroke:#388269,stroke-width:2px
  style postgres fill:#F8FAFC,stroke:#64748B,stroke-width:2px
```

## Major architectural blocks

- **Frontend:** `UserContext` and navigation currently consume role-derived session permissions. React sends the REST request, but the client is not a trusted authorization source. Effective-permission consumption is a future contract.
- **Authentication and URL enforcement:** one profile-conditional `SecurityFilterChain` is configured by `SecurityConfig`. Development authentication selects an internal identity and stores a typed principal in a server session. Postgres URL rules default to deny, except for specifically allowed paths.
- **Implemented user-list authorization:** `PostgresAccessController.getUsers()` explicitly invokes `PermissionAuthorizationService`. After permission success, `visibleUsers(caller)` applies current management-tree visibility before `IdentityService.listAccessUsers(...)` filters active rows by organization and visible IDs. This is a controller call, not a universal filter-chain service invocation or Postgres method-security policy.
- **Identity and authorization:** the authorization service calls `AuthenticatedMarketplaceUserService`, which validates the development principal and resolves the active user and organization through `IdentityService`. The requested action is `users:read` at the caller's organization.
- **Direct resolution:** `PostgresEffectivePermissionsResolver` uses direct grants and catalog/lifecycle/scope rules through `PermissionGrantRepository`. Its returned models preserve scope and version. Roles are not expanded.
- **Hierarchy-aware customer-assignment read:** `GET /api/v1/users/{userId}/customers` is also allowed by the URL rules and explicitly requires organization-scoped `customer-access:read`, a same-organization target, and a self/direct-report/transitive-descendant relationship. It returns the actor/target assignment intersection. This route is not drawn as part of the user-list flow.
- **Hierarchy visibility:** `UserHierarchyService.visibleUsers(...)` filters the user-list result to the actor and active descendants in the current tree. `relationship(...)` is also used for the customer-assignment read; neither relationship nor visibility grants action permissions.
- **Persistence:** the diagram lists migration-defined tables as supporting structures. Their presence does not establish that the current live database applied those migrations.

## Verified request flow

For `GET /api/v1/users`, Spring Security first requires an authenticated session and permits that route in the Postgres profile. The controller explicitly asks for current-organization `users:read`. The authorization service resolves the trusted actor, organization, and exact effective permission through the resolver. A denied permission stops before the user query. On success, the controller obtains current hierarchy-visible user IDs and calls `IdentityService.listAccessUsers(...)`; the query filters active rows by organization and those IDs before returning the response.

Missing authentication yields 401. A missing required grant yields 403. The authorization-data failure path is handled as sanitized 503 in the web-layer tests. Most remaining Postgres business routes are blocked at URL level; this is default-deny coverage, not completed permission-aware endpoint authorization.

## Requirements, scenario, and limitations

An authenticated development user can list organization users only with the direct organization-scoped permission. An `ADMIN` role without that direct grant is denied. The actor identity and organization are loaded from the server-side principal and database record; an `X-User-ID` request header does not replace them.

The Postgres database currently supports `user` and `admin`; the frontend has a legacy `sysadmin` role. Role-derived session permissions remain distinct from the direct effective-permission set. Customer-scoped grants additionally require current customer assignment, but the user-list permission uses organization scope. Global scope is not a universal resource bypass.

External Stellantis authentication, a production login path, general permission-admin APIs, and frontend effective-permission integration are future/incomplete. No successful live database connection or migration state is claimed.

## Current implementation versus target

The diagram traces an implemented development-auth request path for `GET /api/v1/users`: authenticated session, explicit organization-scoped permission check, hierarchy visibility, and organization-filtered response. `GET /api/v1/users/{userId}/customers` is a second integrated permission-aware read with managed-target validation. The diagram does not imply that controller-level authorization is universal or that other Marketplace operations have been integrated.

## Outstanding decisions and limitations

- Extend permission-aware enforcement to each supported business endpoint; URL-level default deny is not an authorization implementation.
- Decide production identity-provider integration and delivery of effective permissions to the React client.
- Define customer ownership and policy for broader resource operations.
- Confirm any checked-out changes are reviewed, merged, and deployed before asserting release status.

## Current checkout discrepancy

The working tree includes uncommitted changes to the Postgres user controller, permission authorization service, hierarchy service, security configuration, identity service/repository, and related tests. Those changes were reviewed: user-list results use hierarchy-visible IDs, and the managed customer-assignment read has explicit permission and relationship checks. The baseline and diagrams reflect the current checkout. Nothing here asserts that these changes are merged or deployed.

## Presentation talking points

- “The URL filter authenticates and restricts routes; the controller then calls the permission service for this specific endpoint.”
- “The user-list query is organization-filtered using the authenticated user's resolved organization.”
- “Direct grants, legacy session roles, and hierarchy context are separate inputs.”
- “The wider business API remains default-denied until each operation receives explicit authorization integration.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [SecurityFilterChain](../../../../backend/src/main/java/com/mockdashboard/backend/config/SecurityConfig.java)
- [Development session selector](../../../../backend/src/main/java/com/mockdashboard/backend/identity/DevSessionController.java)
- [Authenticated identity service](../../../../backend/src/main/java/com/mockdashboard/backend/identity/AuthenticatedMarketplaceUserService.java)
- [PostgresAccessController](../../../../backend/src/main/java/com/mockdashboard/backend/access/PostgresAccessController.java)
- [PermissionAuthorizationService](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionAuthorizationService.java)
- [PostgresEffectivePermissionsResolver](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolver.java)
- [PermissionGrantRepository](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionGrantRepository.java)
- [IdentityService](../../../../backend/src/main/java/com/mockdashboard/backend/identity/IdentityService.java)
- [UserHierarchyService](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/UserHierarchyService.java)
- [User-list authorization tests](../../../../backend/src/test/java/com/mockdashboard/backend/access/PostgresUserListAuthorizationIntegrationTest.java)
- [Permission authorization tests](../../../../backend/src/test/java/com/mockdashboard/backend/authorization/PermissionAuthorizationServiceTest.java)
- [V8 scope/catalog migration](../../../../backend/src/main/resources/db/migration/V8__permission_scopes_reissue_and_development_catalog.sql)
