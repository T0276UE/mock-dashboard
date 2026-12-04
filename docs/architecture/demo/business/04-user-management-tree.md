# Marketplace User Management Tree

**Audience:** Business stakeholders, product owners, solution architects
**Purpose:** Separate organizational reporting relationships from role, customer assignment, and action permission.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 42, "rankSpacing": 56}, "theme": "base"}}%%
flowchart LR
  org["Fictional organization<br/>Northstar Fleet Group"]

  subgraph branch1["MANAGEMENT BRANCH A"]
    adminA["Morgan — ADMIN<br/>role classification"]
    managerA["Casey — USER<br/>role classification"]
    operatorA["Jamie — USER<br/>role classification"]
    peerA["Alex — USER<br/>role classification"]
    adminA -->|"manages"| managerA
    managerA -->|"manages"| operatorA
    adminA -->|"manages"| peerA
  end

  subgraph branch2["MANAGEMENT BRANCH B"]
    userB["Taylor — USER<br/>role classification"]
    adminB["Drew — ADMIN<br/>role classification"]
    operatorB["Sam — USER<br/>role classification"]
    userB -->|"manages"| adminB
    adminB -->|"manages"| operatorB
  end

  org --> adminA
  org --> userB

  subgraph context["SEPARATE ACCESS ATTRIBUTES — ILLUSTRATIVE"]
    customerA["Casey: assigned Customer North"]
    grantA["Casey: vehicles:read<br/>scope Customer North"]
    noAccess["Jamie: no inherited customer<br/>assignment or action grant"]
    assignedOnly["Alex: Customer South assigned<br/>no vehicles:read grant"]
  end

  managerA -. "explicit assignment" .-> customerA
  managerA -. "individual action grant" .-> grantA
  operatorA -. "no inheritance" .-> noAccess
  peerA -. "assignment ≠ action permission" .-> assignedOnly

  note["Management tree shows who manages whom.<br/>It does not grant actions or propagate customers."]
  note -. "governance boundary" .-> branch1
  note -. "governance boundary" .-> branch2

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class org navy;
  class adminA,managerA,operatorA,peerA,userB,adminB,operatorB purple;
  class customerA,grantA green;
  class noAccess red;
  class assignedOnly amber;
  class note gray;

  style branch1 fill:#F5F3FF,stroke:#806AC2,stroke-width:2px
  style branch2 fill:#F5F3FF,stroke:#806AC2,stroke-width:2px
  style context fill:#F8FAFC,stroke:#64748B,stroke-width:1.5px
```

## Major blocks and flow

The two branches represent management relationships only: each arrow means the source manages the target. The labels inside the user cards show role classifications, not grants. The lower access cards illustrate that customer assignments and action permissions are user-specific and independent.

## Requirements and scenario

Managers may need a hierarchy context when a business policy restricts which user records can be viewed or administered. The hierarchy is an input to such an authorization decision, not a permission by itself.

In the example, Casey has an explicit assignment and an illustrative `vehicles:read` customer-scoped grant. Jamie is Casey’s descendant but does not inherit either item. Alex has a separate customer assignment but no matching action permission. The examples describe policy behavior, not live organization data.

## Current implementation versus intended behavior

The backend stores the management structure in versioned JSONB snapshots and can classify direct and transitive relationships. Customer access is explicit per-user, and permission resolution is direct-grant-based. No hierarchy-based customer or action inheritance is implemented. Both shown `ADMIN` and `USER` roles are PostgreSQL-supported; the frontend additionally has a non-persisted legacy `sysadmin` classification.

## Outstanding decisions and limitations

Business policy still needs to choose which operations require a direct report versus any descendant and who may administer hierarchy changes. An `ADMIN` label does not bypass the direct permission architecture. Customer ownership across organizations and delegated authority remain unresolved.

## Presentation talking points

- “The tree means who manages whom—not who automatically receives the same access.”
- “Customer assignment and action grants are evaluated separately.”
- “Roles label responsibilities; they do not create manager-to-subordinate inheritance.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [Management relationship enum](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/ManagementRelationship.java)
- [UserHierarchyService](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/UserHierarchyService.java)
- [Hierarchy relationship tests](../../../../backend/src/test/java/com/mockdashboard/backend/authorization/PostgresUserHierarchyServiceTest.java)
- [Versioned management-tree schema](../../../../backend/src/main/resources/db/migration/V1__identity_hierarchy_baseline.sql)
- [Customer assignment and scope model](../../../../backend/src/main/resources/db/migration/V4__roles_and_neon_access_tables.sql)
