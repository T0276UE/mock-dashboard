# High-Level Technical Architecture

**Status:** Draft - Pending Architecture Review and Approval  
**Document purpose:** Architecture approval, production deployment planning, and stakeholder alignment

## 1. Application Overview

The AIDA Marketplace is an internal and partner-facing marketplace-style entry point for ICS services. Phase 1 provides a React dashboard for discovering marketplace offerings and demonstrating customer access, user administration, management hierarchy, vehicle visibility, VIN upload, and product/compatibility views.

**Implemented in the MVP**
- Role-aware navigation and feature pages for Dashboard, Customers, Products, Vehicles, Compatibility, Management, and Profile.
- Development user/session switching and server-side HTTP sessions.
- PostgreSQL-backed organization, user, role, customer access, management hierarchy, and local VIN records.
- Databricks and PostgreSQL access adapters.
- Management hierarchy snapshots and customer access updates.
- A local permission and grant framework for direct permissions and scoped grants.
- VIN CSV upload and local VIN access APIs.

**Phase 1 scope boundary**
- The repository is a working MVP/demo foundation, not evidence of completed production authentication or infrastructure.
- Many pages use mock or seed data alongside backend integration.
- Real ICS product content, authorization policy integration, partner identity federation, production observability, and production hosting remain outside confirmed MVP scope unless explicitly approved.

## 2. Technology Stack

| Area | Current technology |
|---|---|
| Frontend | React 19, TypeScript 6, Vite 8 |
| UI | CSS and Tailwind CSS 4 configuration |
| Frontend state | React Context and browser session storage |
| Frontend data | Fetch API with feature and service modules |
| Backend | Java 21, Spring Boot 4.1.2 |
| Backend security | Spring Security, Spring Session core |
| API | REST/JSON, OpenAPI draft, Spring Web MVC |
| Persistence | PostgreSQL with JDBC/Hikari; local SQLite support remains in the frontend/repository tooling |
| Schema management | Flyway |
| External data access | Databricks JDBC 2.7.3 |
| Development tooling | npm, Maven, Oxlint, Spring test stack |

## 3. System Architecture

```mermaid
flowchart LR
  User[User / Administrator] --> Browser[React 19 + TypeScript SPA]
  Browser -->|REST / JSON + HTTP session| Backend[Spring Boot 4 API]
  Browser -->|Seed/local access data| Local[(Browser storage / SQLite tooling)]
  Backend -->|JDBC| PostgreSQL[(PostgreSQL)]
  Backend -->|Optional Databricks JDBC| Databricks[(Databricks tables)]
  Identity[Identity Provider] -. "TBD - Pending Confirmation" .-> Backend
  ICS[ICS External Systems] -. Planned integration .-> Backend
  PostgreSQL -. "Neon is used in development scripts; approval TBD" .-> Neon[Database host]
```

### Component view

```mermaid
flowchart TB
  subgraph Frontend
    F1[Feature pages]
    F2[Navigation and route guards]
    F3[UserContext session state]
    F4[Backend/API adapters]
  end

  subgraph Backend
    B1[Authentication and dev-session controllers]
    B2[Identity and management hierarchy]
    B3[User and customer access]
    B4[Permission and grant services]
    B5[Vehicle/VIN services]
  end

  F1 --> F2
  F1 --> F3
  F3 --> F4
  F4 --> B1
  B1 --> B2
  B2 --> B3
  B3 --> B4
  B4 --> B5
  B2 --> Database[(PostgreSQL)]
  B3 --> Database
  B5 --> Database
  B5 -. Optional .-> Databricks[(Databricks)]
```

## 4. Core Application Components

- **Customer access management:** Assigns customer IDs to users and exposes customer access in both PostgreSQL and Databricks-backed flows.
- **User administration:** Lists users and maintains role, status, manager, direct permissions, and customer assignments. Some operations are profile implementation active; the backend role model is `user` or `admin`.
- **Management hierarchy:** Stores append-only versioned organization tree snapshots. Hierarchy determines reporting relationships and, in applicable local authorization code, which users an actor may manage.
- **Permissions engine:** Resolves role permissions plus direct user permissions and scoped customer grants. Manage permissions can support view behavior in the frontend.
- **Vehicles:** Displays vehicle data and filters records by VIN or customer. The MVP uses seed/local data and PostgreSQL or Databricks adapters.
- **VIN upload:** Accepts VIN records or CSV-derived records, validates data, and stores access records; production ingestion and transformation are TBD.
- **Product visibility:** Feature pages and navigation expose products and compatibility information based on effective roles and permissions. Product data is presently mock or seed data.

## 5. Security Architecture

The current implementation has two development-oriented authentication paths:

1. **Local/demo path:** A selected user profile is created through login or switch-user APIs. Spring authorities are populated from role and permission data, and the session is stored in a server-side HTTP session.
2. **PostgreSQL development path:** A UUID user is selected through the development session API, with authorities derived from user role and effective role/permission mappings.

Spring Security protects API routes except explicitly permitted login, logout, development, documentation, and actuator paths. CORS is currently restricted to Vite localhost origins.

Authorization separates concerns:
- **Role:** `user` or `admin` in the PostgreSQL implementation.
- **Direct permission assignment:** permissions assigned to a specific user in the local permission model.
- **Scoped grant:** a permission plus resource type and resource ID, for example customer view/manage.
- **Management relationship:** reporting structure used to define an actor's managed branch.

Management hierarchy does not by itself grant administrative privileges or permissions. Cross-boundary access still requires the relevant role, permission, or scoped grant.

**Production security decisions not yet confirmed:** external identity provider, external identity-to-user mapping, token validation, MFA, session persistence, authorization policy ownership, production CORS, secret management, TLS termination, and audit retention.

## 6. Application Data Flow

1. The SPA loads route metadata and effective session data from `UserContext`.
2. Navigation filters routes using effective roles and permissions.
3. Feature components call typed REST service functions.
4. Spring controllers validate requests and resolve the current authenticated principal.
5. Services apply profile, hierarchy, customer, permission, or VIN logic.
6. Repositories read or update PostgreSQL or Databricks.
7. Controllers return JSON or a standardized error response.
8. The frontend updates context and feature state.

Transaction logging records API method, path, status, duration, headers (with sensitive headers redacted), and a truncated response preview to a local development log file. The generic exception handler returns an HTTP status and JSON error envelope.

## 7. Deployment Architecture

### Current development setup

- Vite runs the frontend on port 5173.
- Spring Boot runs the API on port 8080.
- CORS permits localhost Vite origins.
- Sessions use an in-memory Spring `MapSessionRepository` with an eight-hour inactivity interval.
- The default backend profile uses local/demo and optional Databricks data sources.
- The `postgres` profile uses PostgreSQL and Flyway.
- PostgreSQL, Neon-oriented scripts, and local Databricks tooling may be used during development.

### Proposed production architecture

```mermaid
flowchart TB
  Users[Users] --> DNS[DNS / Load Balancer]
  DNS --> Edge[TLS and application gateway]
  Edge --> SPA[SPA static hosting]
  Edge --> API[Spring Boot API replicas]
  API --> IDP[External identity provider]
  API --> RDBMS[(Production PostgreSQL<br/>host TBD)]
  API --> Secrets[Managed secrets]
  API --> Logs[Centralized logging / monitoring]
  API -. Approved integration .-> ICS[ICS systems]
  API -. Approved integration .-> Databricks[Databricks]
```

The proposed topology is conceptual. Container orchestration, hosting platform, database service, load balancing, autoscaling, network zones, secret storage, CI/CD, and disaster recovery are **TBD - Pending Confirmation**.

## 8. External Dependencies

| Dependency | Status | Note |
|---|---|---|
| PostgreSQL | Implemented for the `postgres` profile | Production database platform and hosting are TBD. |
| Neon | Existing development and smoke-test tooling | Not assumed to be the approved production database. |
| Databricks | Implemented via JDBC and API adapters | Credentials and production table/catalog design require confirmation. |
| Identity provider | Not implemented for production | External IdP, protocol, claims, and provisioning are TBD. |
| ICS systems | Planned | Exact services and integration contracts are TBD. |
| Object storage / S3 | Referenced in mock product data and frontend dependencies | No confirmed production integration or bucket design. |

## 9. Open Architecture Decisions

| Decision | Current position | Required confirmation |
|---|---|---|
| Hosting platform | Not defined | Architecture and infrastructure team |
| Production database | PostgreSQL-based design exists | Approved managed database service and topology |
| Identity provider | Demo/session switching exists | IdP, protocol, MFA, and claims |
| Session model | In-memory development sessions | Shared/managed session approach for replicas |
| Customer and vehicle source of truth | PostgreSQL and/or Databricks | System-of-record and synchronization ownership |
| ICS integration contracts | TBD | APIs, events, ownership, SLAs, and security |
| Secrets and environment management | Environment variables | Approved secret platform and rotation |
| Observability | Local API transaction log | Central logging, metrics, tracing, alerting |
| Deployment and release model | Maven/npm local builds | CI/CD platform and promotion gates |

