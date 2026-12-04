# AIDA Marketplace Permissions Engine — Centralized Access Governance

**Audience:** Department head and business stakeholders
**Purpose:** Explain the business access-governance approach and distinguish the target model from current endpoint coverage.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 44, "rankSpacing": 58, "wrappingWidth": 200}, "theme": "base"}}%%
flowchart LR
  subgraph foundation["ACCESS MANAGEMENT FOUNDATION"]
    direction TB
    identity["Identity and Role Management<br/>Who the user is"]
    catalog["Centralized Permission Catalog<br/>Defines available actions"]
    assignments["Individual Permission Assignments<br/>Direct action grants"]
    customers["Customer Access Management<br/>Which customers are assigned"]
    hierarchy["User Management Hierarchy<br/>Which users they manage"]
  end

  subgraph engine["CENTRALIZED PERMISSIONS ENGINE — TARGET"]
    direction LR
    request(["1. User requests an action<br/>on a business resource"])
    resolve["2. Effective Permissions Resolution<br/>Direct grants + current scope"]
    match["3. Authorization Evaluation<br/>Requested action + resource scope"]
    context["4. Check applicable management<br/>or delegation policy"]
    decision{"5. Authorization Decision<br/>Allow?"}
    request --> resolve --> match --> context --> decision
  end

  subgraph enforcement["ACCESS ENFORCEMENT"]
    direction TB
    allowed["6. ALLOW<br/>Perform authorized operation"]
    denied["6. DENY<br/>Prevent unauthorized operation"]
    capabilities["Protected Marketplace Business Capabilities — target<br/>Customers · Vehicles · Products<br/>User and permission administration"]
    decision -->|Yes| allowed
    decision -->|No| denied
    allowed --> capabilities
  end

  identity -. "trusted identity" .-> request
  catalog -. "defined actions" .-> resolve
  assignments -. "direct action grants" .-> resolve
  customers -. "customer boundary" .-> match
  hierarchy -. "management context" .-> context

  example["Jordan: vehicles:read<br/>Customer A: assignment + grant ✓<br/>Customer B: no match ✕"]
  customers -. "explicit assignment" .-> example
  assignments -. "exact scoped grant" .-> example

  status["Some permission-aware reads integrated<br/>Broader business operations remain incomplete"]
  status -. "implementation boundary" .-> capabilities

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class request,resolve,match,context navy;
  class identity,catalog,assignments blue;
  class customers,hierarchy purple;
  class decision amber;
  class allowed green;
  class denied red;
  class capabilities navy;
  class example amber;
  class status gray;

  style foundation fill:#F8FAFC,stroke:#4777A8,stroke-width:2px
  style engine fill:#EFF6FF,stroke:#173C65,stroke-width:2px
  style enforcement fill:#F8FAFC,stroke:#388269,stroke-width:2px
```

## Major blocks and request flow

- **Access Management Foundation** answers four different questions: who the user is, which actions are individually assigned, which customers are explicitly assigned, and which users the person manages.
- **Centralized Permissions Engine** resolves direct grants, matches the requested action and scope, and applies applicable relationship or delegation policy. A relationship or customer assignment supplies context; neither creates an action permission.
- **Access Enforcement** allows the operation only after a positive decision. The intended governance framework covers customer, vehicle, product, user, and permission administration capabilities.
- The numbered solid path is the target request flow. Dashed connectors show supporting information, not alternate execution routes.

## Business requirements and example

The design separates identity, action authority, customer boundaries, and management context. For example, a user with `vehicles:read` assigned for Customer A can only receive that scoped effective permission if Customer A is also currently assigned. Customer B remains unavailable without its own current assignment and exact customer-scoped grant. There are no VIN- or vehicle-level grants today.

## Current implementation versus target

The central flow is a **target business architecture**, not a claim that every Marketplace action is enforced this way today. Confirmed PostgreSQL permission-aware reads include `GET /api/v1/users` (organization-scoped `users:read`, hierarchy-filtered response) and `GET /api/v1/users/{userId}/customers` (organization-scoped `customer-access:read`, managed-target validation, assignment intersection). Assignment mutations and most other business routes remain denied or unintegrated. Default-deny protection is not equivalent to completed resource-level authorization.

The direct resolver does not expand roles, inherit from managers, or give `ADMIN` an implicit bypass. Permission possession alone does not establish delegation authority. Existing React pages may use local/mock data, and the current session permission contract remains role-derived.

## Outstanding decisions and limitations

Production identity-provider integration, customer ownership across organizations, directly assignable permissions, business-level delegation rules, and the order for integrating customer/vehicle/product/user-management endpoints remain open. The nine catalog definitions are active in V8 but marked `direct_assignment_allowed = false`. The repository does not establish live database migration state.

## Presentation talking points

- “Identity, customer assignment, action permission, and management authority are separate.”
- “Customer A access does not imply Customer B access; scope is checked with the exact action.”
- “The target is centralized governance, while current server-side integration is deliberately narrower.”
- “A denied route is protected from use, but still needs permission-aware integration before it is a supported business capability.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [Spring Security configuration](../../../../backend/src/main/java/com/mockdashboard/backend/config/SecurityConfig.java)
- [Postgres user controller](../../../../backend/src/main/java/com/mockdashboard/backend/access/PostgresAccessController.java)
- [Permission authorization service](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionAuthorizationService.java)
- [Effective permissions resolver](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolver.java)
- [Customer assignment and role defaults](../../../../src/features/management/components/rolePermissions.ts)
