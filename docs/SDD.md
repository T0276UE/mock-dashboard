# Software Design Document (SDD)

**Status:** Draft - Pending Architecture Review and Approval  
**Document purpose:** Technical design reference for implementation, infrastructure, security, and test teams

## 1. Purpose and Scope

This document describes the Phase 1 MVP implementation of the AIDA Marketplace dashboard. The application provides a marketplace-style entry point for ICS offerings and supporting administration workflows.

**Implemented MVP capabilities**
- React feature pages and role/permission-aware navigation.
- Demo and PostgreSQL-backed session contexts.
- Organization users, management hierarchy snapshots, roles, customer assignments, and local VIN records.
- Direct user permission assignments and scoped customer grants in the local authorization implementation.
- Databricks and PostgreSQL access adapters.
- VIN upload/query endpoints and local VIN CSV tooling.

**2027 MVP Features**
- Production identity federation and external claims resolution.
- Compliance ICS service integrations and product master data.
- Vehicle-Product association visibility through ICS
- Production-grade session storage and high availability.
- Managed CI/CD, infrastructure, observability, and disaster recovery.
- Approved production database platform and secrets management.

## 2. Application Design

The application follows a browser SPA plus Spring Boot API design.

- The frontend owns presentation, route metadata, browser session context, and feature-specific mock data.
- The backend owns authenticated API operations, profile and hierarchy services, repository access, request validation, and server-side session state.
- PostgreSQL is the migration-managed persistence model for organization, hierarchy, roles, customer access, and VIN data.
- Databricks is an optional non-PostgreSQL profile integration for customer access and local VIN access.

Communication uses JSON REST APIs. Development switching can send an `x-user-id` header or create a server-side session through the login/dev-session endpoints.

## 3. Frontend Design

- **Framework:** React 19 with TypeScript and Vite.
- **Feature organization:** `src/features/<domain>/pages` and feature components, with shared UI in `src/shared/`.
- **Routing:** Central route metadata in `src/navigation/routes.ts`; route names, roles, and required permissions are declared there.
- **Access control:** `src/navigation/permissions.ts` combines role and permission checks. A manage permission is treated as a superset of the matching view permission.
- **Session state:** `UserContext` manages current user, effective roles/permissions, users, access synchronization, and login/logout state.
- **Persistence:** Browser session storage provides a demo context; backend session data is loaded when enabled through environment flags.
- **API integration:** Typed fetch functions in `src/services/backendApi.ts` and access/sync services for customer and VIN data.
- **Data support:** Seed JSON/SQLite utilities remain separate from the production PostgreSQL design and support local/demo operation.

The frontend role type also includes legacy `sysadmin` values used by mock UI behavior. The checked-in PostgreSQL and Flyway implementation normalizes application roles to `user` or `admin`; stakeholders should confirm whether `sysadmin` remains a supported production role.

## 4. Backend Design

- **Runtime:** Java 21 and Spring Boot 4.1.2.
- **Package organization:** Feature-oriented packages for access, auth, authorization, databricks, identity, API errors, logging, and configuration.
- **Controllers:** Map REST endpoints and perform current-principal validation.
- **Services:** Encapsulate identity, hierarchy, delegation, permissions, customer access, and VIN behavior.
- **Repositories:** Use Spring JDBC/`NamedParameterJdbcTemplate` or `JdbcTemplate` for relational access.
- **Profiles:** The default profile provides demo/local integrations; `postgres` activates PostgreSQL, Flyway, and PostgreSQL-specific controllers.
- **Validation:** Jakarta request validation and `ResponseStatusException` provide typed API failures.
- **Documentation:** OpenAPI draft contract and SpringDoc Swagger UI are available.

Backend classes are independent of frontend state and may be deployed or exercised with no browser session state.

## 5. Database Design

PostgreSQL is the migration-managed database for the `postgres` profile. Flyway migrations V1-V5 are checked in under `backend/src/main/resources/db/migration`.

### Core entities

| Entity | Purpose |
|---|---|
| `organization` | Root organization record |
| `app_user` | Application identity, status, display name, and organization |
| `external_identity` | Mapping between an external issuer/subject and `app_user` |
| `management_tree_head` | Current organization tree and version |
| `management_tree_snapshot` | Append-only versioned JSON management structure |
| `user_roles` | PostgreSQL application role (`user` or `admin`) |
| `customer_access` | Direct user-to-customer assignment |
| `local_vin_access` | VIN and vehicle access record with optional pending customer assignments |

The local authorization implementation additionally references permission catalog, role/permission, direct user-permission, and access-grant tables. The checked-in migration source currently stops at V5, so permission-table migrations or provisioning must be reconciled before the local authorization schema is treated as production-ready.

### Entity relationship

```mermaid
erDiagram
  ORGANIZATION ||--o{ APP_USER : contains
  APP_USER ||--o{ EXTERNAL_IDENTITY : has
  ORGANIZATION ||--o| MANAGEMENT_TREE_HEAD : owns
  MANAGEMENT_TREE_HEAD ||--o{ MANAGEMENT_TREE_SNAPSHOT : versions
  APP_USER ||--o{ MANAGEMENT_TREE_SNAPSHOT : publishes
  APP_USER ||--o{ USER_ROLES : has
  APP_USER ||--o{ CUSTOMER_ACCESS : assigned
  APP_USER o|--o{ LOCAL_VIN_ACCESS : uploads

  ORGANIZATION {
    uuid id PK
    text name
  }
  APP_USER {
    uuid id PK
    uuid organization_id FK
    text display_name
    text email
    text status
  }
  EXTERNAL_IDENTITY {
    text issuer PK
    text subject PK
    uuid user_id FK
  }
  MANAGEMENT_TREE_HEAD {
    uuid tree_id PK
    uuid organization_id FK
    bigint current_version
  }
  MANAGEMENT_TREE_SNAPSHOT {
    uuid tree_id PK
    bigint version PK
    jsonb structure
    int schema_version
    uuid created_by FK
  }
  USER_ROLES {
    uuid userid PK
    text role
  }
  CUSTOMER_ACCESS {
    uuid user_id PK
    text customer_id PK
    uuid granted_by FK
  }
  LOCAL_VIN_ACCESS {
    text vehicle_id PK
    text customer_id
    text vin
    jsonb pending_customer_id
    uuid uploader_user_id FK
  }
```

Flyway V1 creates organization, app user, and append-only management snapshot structures. V2 adds external identity mapping and snapshot publication behavior. V3 seeds organization data and an initial hierarchy. V4 adds role, customer access, and VIN tables plus seed data. V5 updates snapshot publication behavior.

## 6. API Design

API groups include:

- **Authentication:** login, switch-user, current session, logout, and PostgreSQL development session.
- **Users and identity:** list users, current user context, profile role/manager updates, and user summaries.
- **Customer access:** read or replace customer assignments for a user.
- **Management hierarchy:** list/inspect management snapshots and reporting branches.
- **Authorization:** local direct-permission, customer grant, and user-access operations.
- **VIN access:** read/filter and upload local VIN records in PostgreSQL or Databricks-backed profiles.

The OpenAPI draft describes the implemented API contract and local profile variations. Some endpoint behavior differs by Spring profile, as indicated in controller annotations.

## 7. Authentication and Authorization

### Authentication

The MVP is session based. A development login or switch-user action creates an HTTP session and a `UsernamePasswordAuthenticationToken` with role and permission authorities. The PostgreSQL profile similarly supports a development session from a database user UUID.

The mock `x-user-id` filter supplies `USR-001` when no header is present in applicable flows. The backend uses Spring Session's in-memory `MapSessionRepository` in the checked-in configuration. These mechanisms are not a production identity solution.

```mermaid
sequenceDiagram
  participant UI as React UI
  participant API as Spring Security
  participant Svc as Identity/Auth Service
  participant DB as PostgreSQL

  UI->>API: Login/session switch or API request
  API->>Svc: Resolve selected identity or principal
  Svc->>DB: Read user, role, hierarchy, access
  DB-->>Svc: Profile and effective data
  Svc-->>API: Authorities and effective permissions
  API-->>UI: Session context or 401/403/200 response
```

### Authorization

- **Roles:** PostgreSQL supports `user` and `admin`. Mock/local frontend code also contains `sysadmin` and must be reconciled with the production role catalog.
- **Permission catalog:** permission codes such as `dashboard:view`, `customers:view`, `customers:manage`, `vehicles:view`, `vehicles:manage`, `products:view`, and `users:manage` are represented in the frontend and authorization services.
- **Direct assignments:** the local permission repository deletes and replaces `user_permission` rows for a user and combines them with role permissions.
- **Effective permissions:** active users combine role-derived permissions and direct assignments; the frontend also treats manage permission as view permission for route checks.
- **Scoped permissions:** local grant resolution uses permission code, resource type, and resource ID. Customer grants are delegated from an active `customers:manage` grant to a target user's `customers:view` grant.
- **Scopes:** scope is attached to the resource, for example customer ID. The management hierarchy is not itself a permission scope.
- **Spring enforcement:** authentication endpoints permit selected public/dev routes; all other routes require authentication. Local services perform additional permission checks for management and grant operations.

Customer access, hierarchy, and application permissions operate independently:
- Customer access defines which customer records a user may view.
- Hierarchy defines organizational reporting relationships.
- Permissions define application capabilities and may be role-derived or directly assigned.

They may be combined for a workflow, but one does not automatically imply the others.

## 8. Customer Access and Management Hierarchy

Customer access is stored in `customer_access` in PostgreSQL or in customer access tables in the Databricks profile. Replacement operations can record grantor and timestamp in the PostgreSQL schema.

The management hierarchy is stored as a JSON structure in append-only snapshots with a head row containing the current version. Services calculate direct reports, peers, and a path to root. Administrator sessions can view a broader organization depth; manager sessions see their reporting branch. These views do not confer role or permission authority.

Hierarchy services prevent cycle-producing assignments and require active profiles. Permission delegation also checks whether the target is within the actor's management branch and whether the actor possesses permissions or customer scope being delegated.

## 9. Vehicle and Product Management

Vehicle visibility is determined by feature permissions and the selected customer/VIN access source. The local VIN table contains VIN, vehicle metadata, customer assignment, optional pending customer IDs, test classification, and uploader identity.

VIN upload supports CSV-derived records and request payloads. The PostgreSQL profile normalizes VINs and uploads them to `local_vin_access`; the Databricks profile can query and upload equivalent tables. Query limits are capped in the backend.

Product and compatibility pages currently use repository mock/seed data. No definitive product-to-customer entitlement model or external product catalog is implemented in PostgreSQL migrations.

## 10. Error Handling and Auditing

`GlobalExceptionHandler` returns JSON `ApiErrorResponse` records for validation, `ResponseStatusException`, and unexpected exceptions. The generic exception response does not expose internal exception details.

`ApiTransactionLoggingFilter` logs API requests and responses locally under the system temp directory in `mock-dashboard-backend/api-transactions.log`. It records request ID, timestamp, outcome, method, path, status, duration, headers, and a 1024-character response preview. Authorization and cookie/token headers are redacted.

Management snapshot publication records an actor and reason. Customer grants record granted-by and timestamp in PostgreSQL. The repository does not contain a mature security-event audit store or centralized audit service; retention and SIEM integration are TBD.

## 11. Testing Strategy

**Existing frontend test**
- A Node test exists for role permission behavior in `src/features/management/components/rolePermissions.test.js`.
- npm scripts provide lint and production build validation.

**Existing backend tests**
- Authorization customer access flows.
- Permission evaluator behavior.
- Delegation and hierarchy behavior.
- PostgreSQL JDBC configuration.
- Databricks controllers and services.
- Local VIN upload support.
- Development session and identity services.
- Management tree controllers.

**Proposed production requirements**
- End-to-end authentication and authorization tests using a representative external identity fixture.
- Database integration tests on the approved PostgreSQL platform.
- Flyway upgrade, rollback, and migration compatibility tests.
- Controller contract tests against OpenAPI.
- Frontend route and permission smoke tests.
- VIN upload validation and customer visibility tests.
- CI gates for lint, unit tests, builds, dependency/security checks, and migration validation.

## 12. Deployment and Configuration

### Environment configuration

- Frontend: Vite environment variables select backend session and customer access behavior and API base URL.
- Backend: datasource, Flyway, Databricks, and application settings are environment-backed.
- CORS: checked-in development origins are localhost/127.0.0.1 on port 5173.
- Server: Spring Boot listens on port 8080.

### Build process

- Frontend: `npm run build` runs TypeScript project build and Vite.
- Backend: Maven builds a Spring Boot executable JAR.
- Database: Flyway runs migrations for the `postgres` profile.

### Operations

CI/CD, secret management, environment promotion, TLS, health checks, container packaging, database backups, and monitoring are not defined in the repository and must be confirmed before production approval.

## 13. Assumptions and Open Decisions

- PostgreSQL is confirmed for the MVP persistence design, but the production hosting service is not.
- Neon is demonstrated as a development PostgreSQL option, not an approved production provider.
- The external identity provider and claims-to-user mapping are TBD.
- The `sysadmin` frontend role is legacy/demo UI behavior; PostgreSQL currently supports only `user` and `admin`.
- Direct-permission and grant database migrations must be reconciled because the checked-in migration source and local authorization package are not fully aligned.
- Databricks is a supported adapter, but catalog/table ownership and credentials are TBD.
- ICS service integrations, product catalogs, entitlement rules, and event sources are TBD.
- Current sessions are in-memory and require a production session strategy for replicas.
- Existing logging is local-development-oriented and is not a complete audit or observability solution.
- There is no approved production network, HA, backup, recovery, security standard, or release-process design in the repository.
