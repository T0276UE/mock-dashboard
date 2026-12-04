# Authorization Request Sequence — User List

**Audience:** Solution architects and developers
**Purpose:** Trace the checked-out `GET /api/v1/users` request through authentication, explicit permission authorization, hierarchy filtering, and the organization-filtered query.

## Diagram

```mermaid
%%{init: {"sequence": {"diagramMarginX": 24, "diagramMarginY": 18, "actorMargin": 42, "messageMargin": 28, "mirrorActors": false}, "theme": "base", "themeVariables": {"actorBkg": "#DBEAFE", "actorBorder": "#173C65", "actorTextColor": "#173C65", "actorLineColor": "#64748B", "signalColor": "#173C65", "signalTextColor": "#173C65", "labelBoxBkgColor": "#FFF3DD", "labelBoxBorderColor": "#C58B2A", "labelTextColor": "#173C65", "noteBkgColor": "#F1F5F9", "noteBorderColor": "#94A3B8", "noteTextColor": "#334155", "activationBkgColor": "#DCEEE7", "activationBorderColor": "#388269", "sequenceNumberColor": "#173C65"}}}%%
sequenceDiagram
  autonumber
  participant React as React client
  participant Security as Spring Security
  participant Controller as PostgresAccessController
  participant PermAuth as PermissionAuthorizationService
  participant AuthUser as AuthenticatedMarketplaceUserService
  participant Identity as IdentityService
  participant Hierarchy as UserHierarchyService
  participant Resolver as PostgresEffectivePermissionsResolver
  participant Grants as PermissionGrantRepository
  participant DB as PostgreSQL
  participant Errors as GlobalExceptionHandler

  React->>Security: GET /api/v1/users
  alt Missing authenticated session
    Security-->>React: 401 Unauthorized
  else Authenticated development session
    Security->>Controller: Permit matched route
    Controller->>PermAuth: requireCurrentOrganizationPermission(authentication, "users:read")
    PermAuth->>AuthUser: requireCurrentUser(authentication)
    AuthUser->>Identity: requireUserById(principal.userId)
    Identity->>DB: Read active user and organization
    DB-->>Identity: User identity
    Identity-->>AuthUser: Active user
    AuthUser-->>PermAuth: Trusted actor and organization
    PermAuth->>Resolver: hasPermission(userId, "users:read", "organization", orgId)
    Resolver->>Identity: requireUserById(userId)
    Identity->>DB: Re-read active user and organization
    DB-->>Identity: User identity
    Identity-->>Resolver: Current organization
    Resolver->>Resolver: resolve(userId)
    alt Resolver grant or state read fails
      Resolver->>Grants: findDirectGrants(userId)
      Grants->>DB: Read grants and permission definitions
      DB--xGrants: DataAccessException
      Grants-->>Resolver: DataAccessException
      Resolver-->>PermAuth: Exception propagates
      PermAuth-->>Controller: Exception propagates
      Controller->>Errors: Handle data-access failure
      Errors-->>React: 503 sanitized authorization-data error
    else Resolver reads succeed
      Resolver->>Grants: findDirectGrants(userId)
      Grants->>DB: Read grants with definition status
      DB-->>Grants: Direct grant projections
      Grants-->>Resolver: Direct grants
      opt Effective customer-scoped grants exist
        Resolver->>Identity: getCustomerAccess(userId)
        Identity->>DB: Read explicit customer assignments
        DB-->>Identity: Current assignment IDs
        Identity-->>Resolver: Current assignment set
      end
      Resolver->>Grants: findStateVersion(userId)
      Grants->>DB: Read permission state version
      DB-->>Grants: Version or no row
      Grants-->>Resolver: Current version (0 if absent)
      Resolver->>Resolver: Build effective set and compare exact permission scope
      Resolver-->>PermAuth: hasPermission = true/false
      alt Missing exact organization-scoped grant
        PermAuth-->>Controller: ResponseStatusException(FORBIDDEN)
        Controller->>Errors: Handle authorization denial
        Errors-->>React: 403 Forbidden
      else Matching grant
        PermAuth-->>Controller: Authorized actor and organization
        Controller->>PermAuth: visibleUsers(actor)
        PermAuth->>Hierarchy: visibleUsers(actorId, orgId)
        Hierarchy->>Identity: Load active status and current manager tree
        Identity->>DB: Read organization users and versioned tree snapshot
        DB-->>Identity: Statuses and current hierarchy
        Identity-->>Hierarchy: Current tree data
        Hierarchy-->>PermAuth: Actor/descendant IDs and manager map
        PermAuth-->>Controller: Visible user IDs
        Controller->>Identity: listAccessUsers(orgId, visibleIds, managerMap)
        Identity->>DB: Query active users by organization and visible IDs
        DB-->>Identity: Filtered user rows
        Identity-->>Controller: AccessUser list
        Controller-->>Security: Authorized response
        Security-->>React: 200 user list
      end
    end
  end

```

## Major architectural blocks

- **React and Spring Security:** React sends the request; the profile-specific filter requires an authenticated server session and permits the matching route. Missing authentication ends at the filter with 401.
- **Controller and permission service:** `PostgresAccessController.getUsers()` explicitly calls `PermissionAuthorizationService.requireCurrentOrganizationPermission(...)`; the filter chain does not universally call this service.
- **Trusted identity:** `AuthenticatedMarketplaceUserService.requireCurrentUser(...)` checks the internal typed principal and asks `IdentityService` for an active user and organization.
- **Permission resolver and persistence:** `hasPermission(...)` calls `resolve(...)`, which revalidates the user, retrieves direct grants and permission state version, and conditionally reads customer assignments for effective customer-scoped grants. It returns a boolean exact-match result; the `EffectivePermissionSet` is internal to resolution.
- **Hierarchy and query:** after permission success, `UserHierarchyService.visibleUsers(...)` applies current management-tree visibility. `IdentityService.listAccessUsers(...)` queries only active users in the authenticated organization and visible set.
- **Error handling:** authorization denial is returned as 403. The global exception handler maps `DataAccessException` to a sanitized 503; internal database details are not returned.

## Flow explanation

The sequence shows two distinct permission-service identity lookups: the authorization service establishes the trusted caller, then `resolve(...)` validates the user whose direct grants are being evaluated. On successful permission evaluation, the controller applies hierarchy visibility before the organization-filtered business query. A permission failure stops before hierarchy enumeration and before the user query.

The optional customer-assignment read only occurs when the user's otherwise effective grants include customer-scoped rows. It is not a delegation or customer-owner lookup.

## Requirements and illustrative scenario

An authenticated development user with a matching direct `users:read` permission at their current organization receives only active rows within the organization and current hierarchy-visible user IDs. Without that exact grant, the request is denied even for an ADMIN. A missing session is a separate 401 path.

## Current implementation versus intended behavior

The sequence corresponds to controller and resolver code plus web-layer tests. The tests mock identity and permission data seams; this diagram does not claim successful live PostgreSQL execution. Other business routes remain default-denied or lack equivalent permission-aware integration. The React session contract remains role-derived.

## Outstanding decisions and limitations

- External identity-provider authentication is not implemented; this path uses an internal development selector and server session.
- The customer-to-organization ownership relationship is not established by this flow.
- The permission service is not a universal Spring Security filter or Postgres method-security policy.
- Broader API protection, role/manager administration, customer assignment mutation, and frontend effective-permission delivery remain incomplete.

## Presentation talking points

- “Authentication gates the route; controller code requests a specific business permission.”
- “The exact organization-scoped grant is checked before hierarchy filtering and data retrieval.”
- “A hierarchy relationship narrows visible users but does not grant `users:read`.”
- “A resolver database failure is surfaced as a sanitized 503, not converted to an empty permission result.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [Postgres user controller](../../../../backend/src/main/java/com/mockdashboard/backend/access/PostgresAccessController.java)
- [SecurityFilterChain](../../../../backend/src/main/java/com/mockdashboard/backend/config/SecurityConfig.java)
- [Permission authorization service](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionAuthorizationService.java)
- [Authenticated Marketplace user service](../../../../backend/src/main/java/com/mockdashboard/backend/identity/AuthenticatedMarketplaceUserService.java)
- [Identity service](../../../../backend/src/main/java/com/mockdashboard/backend/identity/IdentityService.java)
- [Hierarchy visibility service](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/UserHierarchyService.java)
- [Effective permissions resolver](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolver.java)
- [Permission grant repository](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionGrantRepository.java)
- [Global exception handler](../../../../backend/src/main/java/com/mockdashboard/backend/api/GlobalExceptionHandler.java)
- [Postgres user authorization tests](../../../../backend/src/test/java/com/mockdashboard/backend/access/PostgresUserListAuthorizationIntegrationTest.java)
