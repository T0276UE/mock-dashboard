# AIDA Marketplace — High-Level Business Architecture

**Audience:** Department head, business stakeholders, product owners
**Purpose:** Place the current Marketplace experience in its business ecosystem and distinguish existing UI/data foundations from future connected-service capabilities.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 46, "rankSpacing": 64}, "theme": "base"}}%%
flowchart LR
  users["Business administrators<br/>and authorized users"]

  subgraph marketplace["AIDA MARKETPLACE — MARKETPLACE-OWNED"]
    experience["Unified Marketplace experience<br/>React application — implemented"]
    governance["Identity, access<br/>and governance"]
    customer["Customer access<br/>explicit assignments"]
    vehicle["Vehicle experience<br/>local/demo data"]
    products["Product discovery<br/>frontend experience"]
    usermgmt["User management<br/>partial backend"]
    lifecycle["Connected service lifecycle<br/>TARGET"]
    visibility["Operational visibility<br/>TARGET"]
    experience --> governance
    experience --> customer
    experience --> vehicle
    experience --> products
    experience --> usermgmt
    customer -. "future service orchestration" .-> lifecycle
    vehicle -. "future compatibility inputs" .-> lifecycle
    products -. "future eligibility inputs" .-> lifecycle
    lifecycle -. "future status and events" .-> visibility
  end

  subgraph enterprise["EXTERNAL ENTERPRISE SYSTEMS"]
    ics["ICS<br/>service capabilities"]
    vp["Vehicle Profile"]
    data["Enterprise data services<br/>Databricks connectivity configured"]
  end

  users --> experience
  data -. "configured data access; coverage varies" .-> customer
  data -. "local VIN data integration" .-> vehicle
  lifecycle -. "future compatibility / activation" .-> ics
  lifecycle -. "future vehicle context" .-> vp
  data -. "future synchronization" .-> visibility

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class experience,governance navy;
  class users,customer,vehicle,products,usermgmt blue;
  class lifecycle,visibility amber;
  class ics,vp,data gray;

  style marketplace fill:#EFF6FF,stroke:#173C65,stroke-width:2px
  style enterprise fill:#F8FAFC,stroke:#64748B,stroke-width:2px
```

## Major blocks and flow

- **Marketplace-owned:** React brings together customer, vehicle, product, user-management, and governance experiences. Current pages and data are mixed between real backend, local, and mock implementations.
- **External enterprise systems:** ICS and Vehicle Profile are shown as external business capabilities, not as verified live integrations. Databricks connectivity is configurable for selected customer-access and local-VIN data.
- **Target lifecycle:** compatibility, activation/deactivation, synchronization, and broader operational visibility are represented as future integration paths. The current compatibility page is a demo status display, not an evidenced ICS compatibility transaction.

## Business requirements and scenario

Business administrators and authorized users need one place to find customers, vehicles, and products and to manage access. The target architecture brings these experiences together while retaining clear ownership boundaries between Marketplace and enterprise systems.

## Current implementation versus target

The React shell, role-aware navigation, customer/product/vehicle/compatibility pages, user-management view, and selected backend/data integrations are present. The repository does not show end-to-end protected service APIs for all these capabilities. Connected service lifecycle and external ICS/Vehicle Profile transactions are target capabilities only.

## Outstanding decisions and limitations

Define authoritative system ownership for customer, vehicle, and product data; the integration contracts for ICS and Vehicle Profile; synchronization responsibilities; and which Marketplace operations must use backend authorization. A frontend page is not evidence that the underlying enterprise operation is integrated.

## Presentation talking points

- “Marketplace is the user-facing access and discovery layer, not a replacement for ICS or Vehicle Profile.”
- “Some existing views are demo/local; future lifecycle integration is separated explicitly.”
- “The target brings customer, vehicle, product, and access experiences under one coherent entry point.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [Repository overview and business objective](../../../../README.md)
- [Frontend route map](../../../../src/navigation/routes.ts)
- [Compatibility demo page](../../../../src/features/compatibility/pages/CompatibilityPage.tsx)
- [Databricks connection properties](../../../../backend/src/main/java/com/mockdashboard/backend/databricks/DatabricksJdbcProperties.java)
