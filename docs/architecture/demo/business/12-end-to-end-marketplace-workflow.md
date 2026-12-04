# End-to-End Marketplace Business Workflow

**Audience:** Department head, business stakeholders, product owners, solution architects
**Purpose:** Show how Marketplace access governance is intended to support user administration, customer access, vehicle and product experiences, and future connected-service lifecycle capabilities.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 42, "rankSpacing": 58}, "theme": "base"}}%%
flowchart LR
  admin["Organization administrator"]
  onboard["User onboarding<br/>future capability"]
  setup["Manage existing roles/access<br/>legacy UI; backend updates incomplete"]
  customers["Explicit customer assignments<br/>data + managed read exist;<br/>assignment writes denied"]
  operator["Fleet operator"]
  session["React UserContext<br/>legacy role-derived session"]
  select["Select assigned customer<br/>UI data may be local/mock"]
  access["Marketplace authorization<br/>per operation and resource scope"]
  decision{"Access allowed?"}
  denied["Operation denied<br/>or route default-denied"]
  allowed["Authorized business request<br/>target broader integration"]
  search["Vehicle search + filtering<br/>existing UI; service coverage incomplete"]
  vin["VIN upload / staging<br/>UI + local data model;<br/>Postgres route denied"]
  products["Product discovery<br/>existing UI; data may be local/mock"]
  compatibility{"ICS compatibility<br/>decision — separate from access"}
  activate["Activation / deactivation<br/>future capability"]
  lifecycle["Operational and lifecycle visibility<br/>future capability"]
  grants["Direct grants<br/>V8 default non-assignable;<br/>temporary dev overrides only"]
  existing["Current protected reads:<br/>user list + managed customer-access view"]
  ics["ICS<br/>future integration"]
  vehicleProfile["Vehicle Profile<br/>future integration"]
  data["Enterprise data services<br/>coverage varies"]

  admin --> onboard --> setup --> customers
  operator --> session --> select --> access --> decision
  customers -. "customer assignment context;<br/>not an action permission" .-> select
  grants -. "future permission consumer" .-> access
  decision -->|No| denied
  decision -->|Yes, target flow| allowed
  allowed --> search
  allowed --> vin
  allowed --> products
  search --> compatibility
  vin --> compatibility
  products --> compatibility
  compatibility -->|Compatible, subject to policy| activate --> lifecycle
  compatibility -->|Not compatible| lifecycle
  existing -. "current integration boundary" .-> access
  ics -. "compatibility + service lifecycle" .-> compatibility
  vehicleProfile -. "vehicle context" .-> compatibility
  data -. "configured data access" .-> customers
  data -. "VIN data source" .-> vin

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class admin,operator,session,select,search,products blue;
  class setup,customers,vin amber;
  class access,allowed navy;
  class decision,compatibility amber;
  class denied red;
  class onboard,grants,existing,data,ics,vehicleProfile,activate,lifecycle gray;
```

## Major architectural blocks

- **User and access administration:** the React management UI contains role, manager, and customer-access controls for existing users; no user-onboarding workflow was found. The current backend exposes a protected managed-target assignment read, but assignment mutations and role/manager updates are denied in the Postgres profile. Direct permission administration is not integrated.
- **Marketplace user experience:** React provides customer, vehicle, VIN, product, and compatibility pages. The existing session contract is role-derived, and feature pages may use local/mock data. A visible feature or client-side access check does not prove that a protected backend operation exists.
- **Authorization boundary:** the target flow requires server-side permission and resource-scope checks for each business operation. Current confirmed Postgres permission-aware reads are the user list and managed customer-assignment view; most customer/vehicle/product/VIN operations are denied or not integrated.
- **Connected-service lifecycle:** compatibility, activation/deactivation, enterprise synchronization, and broader operational visibility are target capabilities. ICS and Vehicle Profile are external systems, not verified live integrations in the current repository.
- **Separate decisions:** Marketplace authorization determines whether this user may request an operation in a resource scope. ICS compatibility determines whether a vehicle/product/service combination is supported. One decision does not imply the other.

## Flow explanation

An organization administrator would onboard an operator, establish role and customer context, and eventually configure eligible direct permissions. The fleet operator uses the Marketplace to select an assigned customer and explore vehicles and products. In the target, each operation reaches a server-side permission check; after authorization, a separate compatibility decision may use vehicle and product context from external systems. Activation and lifecycle visibility remain future workflow steps.

The diagram labels the current UI and backend boundary rather than implying the entire flow is already operational. V8 seeds nine non-assignable permission definitions; a separate guarded development utility can temporarily enable selected definitions for controlled provisioning but is not a user-facing administration path.

## Requirements and illustrative scenario

A fictional fleet operator selects an explicitly assigned customer, searches vehicles, stages a VIN, and explores products. The user's customer assignment is context, not an automatic `vehicles:read`, `vehicles:upload`, or `products:read` permission. A future service must authorize the requested operation and exact scope. ICS compatibility remains a separate evaluation, even when Marketplace access succeeds.

## Current implementation versus intended behavior

- **Present:** React management/customer/vehicle/product/compatibility experiences; legacy role-derived UserContext; Postgres identity, role, customer-assignment and local VIN structures; a development-only identity selector; two controller-integrated permission-aware reads.
- **Incomplete:** Postgres customer-assignment writes, role/manager mutations, direct permission administration UI/API, broad resource authorization, and effective-permission delivery to React.
- **Future:** User onboarding, production identity provider, protected customer/vehicle/product APIs, direct-permission administration, ICS/Vehicle Profile compatibility integration, activation/deactivation, and operational lifecycle synchronization.

No live database state, applied migrations, deployed environment, or successful external integration is claimed.

## Outstanding decisions and limitations

- Define onboarding and production identity ownership, role semantics, direct grant eligibility, and who may administer each scope.
- Establish customer-to-organization ownership and enforce customer/resource boundaries.
- Integrate server-side permission-aware endpoints before describing vehicle, VIN, product, compatibility, or lifecycle operations as authorized.
- Define ICS/Vehicle Profile interfaces and separate compatibility outcomes from Marketplace access outcomes.
- Decide activation/deactivation, synchronization, and lifecycle event responsibilities.

## Presentation talking points

- “The business journey is broader than today's authorized API surface.”
- “Customer assignment narrows context but does not grant every action.”
- “Marketplace access and ICS compatibility are separate decisions.”
- “Vehicle lifecycle automation is a target integration, not current MVP behavior.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [React UserContext](../../../../src/context/UserContext.tsx)
- [Frontend management page](../../../../src/features/management/pages/ManagementPage.tsx)
- [User permission manager](../../../../src/features/management/components/UserPermissionManager.tsx)
- [Frontend API client](../../../../src/services/backendApi.ts)
- [Postgres user controller](../../../../backend/src/main/java/com/mockdashboard/backend/access/PostgresAccessController.java)
- [SecurityFilterChain](../../../../backend/src/main/java/com/mockdashboard/backend/config/SecurityConfig.java)
- [Local VIN controller and repository](../../../../backend/src/main/java/com/mockdashboard/backend/databricks/PostgresAccessDataController.java)
- [Compatibility demo page](../../../../src/features/compatibility/pages/CompatibilityPage.tsx)
- [Databricks access configuration](../../../../backend/src/main/java/com/mockdashboard/backend/databricks/DatabricksJdbcProperties.java)
