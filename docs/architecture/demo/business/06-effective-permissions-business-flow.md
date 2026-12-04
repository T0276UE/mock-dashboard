# Effective Permissions Resolver — Business Flow

**Audience:** Business stakeholders, product owners, solution architects
**Purpose:** Explain how stored grants become current effective access, and distinguish that resolution from an authorization decision for a specific request.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 44, "rankSpacing": 60}, "theme": "base"}}%%
flowchart LR
  identify["1. Identify active<br/>Marketplace user"]
  retrieve["2. Retrieve direct grants<br/>and permission definitions"]
  validity["3. Check active definition,<br/>user/org, revocation and expiry"]
  valid{"Grant valid<br/>right now?"}
  exclude["4. Exclude revoked,<br/>expired, inactive or unknown"]
  scope["5. Validate supported scope<br/>against current context"]
  customerScope{"Customer-scoped<br/>permission?"}
  assigned{"Currently assigned<br/>to that customer?"}
  build["6. Build effective permissions<br/>with exact scope retained"]
  consume["7. Provide resolved set<br/>to authorization consumers"]
  request["Authorization separately asks:<br/>may this operation run<br/>on this requested resource?"]

  identify --> retrieve --> validity --> valid
  valid -->|No| exclude
  valid -->|Yes| scope --> customerScope
  customerScope -->|No| build
  customerScope -->|Yes| assigned
  assigned -->|No| exclude
  assigned -->|Yes| build
  build --> consume --> request

  subgraph example["ILLUSTRATIVE ACCESS SNAPSHOT"]
    good["Valid: dashboard:view<br/>global — included"]
    revoked["Revoked: vehicles:upload<br/>Customer North — excluded"]
    removed["Persisted vehicles:read grant<br/>Customer South assignment removed"]
    ineffective["Ineffective now<br/>not automatically revoked"]
    removed --> ineffective
  end

  validity -. "revoked grant check" .-> revoked
  build -. "included result" .-> good
  assigned -. "current assignment gate" .-> removed

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class identify,retrieve,validity,scope navy;
  class valid,assigned amber;
  class build,consume,good green;
  class request blue;
  class exclude,revoked,ineffective red;
  class removed purple;
  style example fill:#F8FAFC,stroke:#64748B,stroke-width:1.5px
```

## Major blocks and flow

The resolver starts with an active internal Marketplace identity and evaluates direct permission records against the active catalog, revocation and expiry state, organization, and scope. Customer scope is intersected with the user’s current explicit assignments. Included `EffectivePermission` values retain permission code and scope.

Resolution answers **what is currently effective for this user**. Authorization separately evaluates **whether a particular requested operation on a particular resource is allowed**.

## Requirements and illustrative scenario

- A valid `dashboard:view` global grant can be returned with its global scope.
- A revoked `vehicles:upload` grant is excluded.
- If a customer assignment is removed, a stored grant for that customer no longer contributes an effective permission. The grant row is not automatically revoked by the assignment change.
- A role, management relationship, or customer assignment alone does not create an action permission.

The example is illustrative, not live data. V8 marks all nine definitions non-assignable, so normal repository grant calls reject them. A separate guarded development utility can temporarily enable selected definitions for controlled provisioning; it is not an end-user access-management path and was not run for this review.

## Current implementation versus intended behavior

Direct grant resolution is implemented in the Postgres resolver and covered by repository tests. The existing React session contract still exposes role-derived permissions, not this effective permission set. The user-list endpoint is the confirmed business consumer; broader APIs and frontend consumption remain unintegrated.

## Outstanding decisions and limitations

Assignment policy and customer-to-organization ownership remain unresolved. No vehicle/VIN/product-level scope, automatic grant inheritance, manager inheritance, or cascading revocation is implemented.

## Presentation talking points

- “Resolved access is a current snapshot, not an authorization verdict.”
- “Customer assignment and exact customer-scoped action permission must both hold.”
- “Removing customer access makes the grant ineffective but leaves grant history intact.”
- “The role-derived React session and direct resolver output are separate today.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [Effective permissions resolver](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolver.java)
- [Grant lifecycle validity](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/model/DirectPermissionGrant.java)
- [Customer assignment intersection tests](../../../../backend/src/test/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolverTest.java)
- [V8 catalog and scope migration](../../../../backend/src/main/resources/db/migration/V8__permission_scopes_reissue_and_development_catalog.sql)
