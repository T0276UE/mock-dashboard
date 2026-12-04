# Controlled Permission Delegation

**Audience:** Department head, product owners, solution architects
**Purpose:** Separate a future governed delegation workflow from the grant/revoke persistence operations already present in the repository.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 42, "rankSpacing": 58}, "theme": "base"}}%%
flowchart LR
  subgraph target["PROPOSED USER-FACING DELEGATION WORKFLOW"]
    grantor["Granting user"]
    request["Requested permission<br/>and scope"]
    recipient["Recipient user"]
    eligibility["Validate recipient<br/>and requested scope"]
    management["Management relationship<br/>(only where policy applies)"]
    authority["Check delegation authority<br/>separately from permission possession"]
    decision{"Delegation policy<br/>approves request?"}
    approved["Approved request"]
    rejected["Rejected request<br/>no access change"]
    grantor --> request --> recipient --> eligibility --> management --> authority --> decision
    decision -->|Yes| approved
    decision -->|No| rejected
  end

  boundary["Same-organization actor/recipient check exists<br/>but is not a delegation policy"]
  distinct["Permission possession and management<br/>relationship do not by themselves<br/>authorize delegation"]
  approved -. "proposed integration; no public admin API" .-> repository["Existing transactional grant/revoke persistence<br/>development provisioning utility only"]
  repository --> grantGate{"Grant checks:<br/>active + assignable definition,<br/>scope, organization, version?"}
  repository --> revokeGate{"Revoke checks:<br/>active grant, same organization,<br/>expected version?"}
  grantGate -->|No| grantDenied["Grant rejected"]
  grantGate -->|Yes| grantTx["Transactional grant<br/>advance state version"]
  revokeGate -->|No| revokeDenied["Revoke rejected"]
  revokeGate -->|Yes| revokeTx["Transactional soft revoke<br/>advance state version"]
  grantTx --> audit["Append audit event<br/>retain grant lifecycle"]
  revokeTx --> audit
  audit --> records["Permission grant + state + audit records"]

  boundary -. "repository boundary" .-> repository
  management -. "policy context only" .-> distinct
  distinct -. "must be established separately" .-> authority
  catalog["V8 default: nine active, non-assignable definitions<br/>selected dev-only flags can be temporary"]
  catalog -. "grant precondition" .-> grantGate
  limitation["No cascading revocation policy<br/>or automatic manager inheritance"]
  audit -. "revocation changes one grant" .-> limitation

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class grantor,request,approved blue;
  class eligibility,authority,grantGate,revokeGate amber;
  class management purple;
  class decision amber;
  class repository,grantTx,revokeTx,audit,records green;
  class rejected,grantDenied,revokeDenied red;
  class boundary,distinct,catalog,limitation gray;

  style target fill:#EFF6FF,stroke:#173C65,stroke-width:2px
```

## Major architectural blocks

- **Proposed delegation workflow:** a granting user requests a permission and scope for a recipient. A future policy must evaluate recipient eligibility, organization boundaries, and explicit delegation authority before approval.
- **Separate authority:** possessing a permission, sharing an organization, or managing a recipient does not by itself establish the authority to delegate that permission. The management relationship may be an applicable policy input, not an automatic grant rule.
- **Existing persistence:** `PermissionGrantRepository.grant(...)` and `revoke(...)` perform transactional persistence, state versioning, and audit writes. They are not exposed through a general Postgres permission-administration API; the observed main-code call site is an opt-in development provisioning utility.
- **Current persistence constraints:** grant creation requires a same-organization actor and target, valid scope, current expected state version, future expiry when supplied, and an active directly assignable catalog definition. Customer scope must match the target's current customer assignment. Revoke requires same organization, a current expected version, and an active grant row.
- **Current catalog limitation:** V8 seeds nine active definitions with `direct_assignment_allowed = false`. Normal repository grant calls therefore reject those definitions. The opt-in non-web development provisioning utility can temporarily enable selected catalog flags for controlled scenarios and has guarded cleanup to restore original values; it is not user-facing administration and was not run in this review.
- **Audit and lifecycle:** successful operations advance version and append `GRANT`/`REVOKE` audit events. Revocation is soft state on an individual grant. No cascading revocation workflow is implemented.

## Flow explanation

The proposed business workflow ends at a policy decision. The dashed connector to existing persistence marks a missing integration boundary, not an available end-user operation. Even if a future policy approves a request, the repository independently enforces database and catalog preconditions. Current repository constraints are not a complete delegation authorization policy.

## Requirements and illustrative scenario

A hypothetical organization supervisor requests `customers:read` for a subordinate at one currently assigned customer. A future policy must determine whether the supervisor is authorized to grant that permission and scope, whether the recipient and customer are eligible, and whether the operation is allowed for that management relationship. The example is illustrative and does not imply that V8 allows the grant or that the user-facing workflow exists.

## Current implementation versus intended behavior

Transactional grant/revoke persistence, optimistic state versions, and append-only audit events are implemented and tested. A public Postgres permission administration API and user-facing delegation decision workflow are not integrated. V8 defaults all nine definitions to non-assignable; the controlled development utility can temporarily override selected flags, but does not supply end-user delegation policy. A separate local-profile legacy `DelegationService` has its own role/permission and management checks; it is not the Postgres direct-grant policy. No claim is made that any current actor may delegate solely because of their role, permission possession, or management relationship.

## Outstanding decisions and limitations

- Define delegation authority independently from permission possession.
- Decide same-level management and direct-report versus descendant eligibility.
- Decide role assignment authority and whether roles may be delegated through this workflow.
- Decide customer ownership/recipient constraints and who can approve each scope.
- Define cascading or non-cascading revocation when managers, roles, customer assignments, or organization membership change.
- Enable specific catalog definitions for direct assignment only after policy approval and API integration.

## Presentation talking points

- “A grant row is a persistence result, not proof the grantor was authorized to delegate.”
- “Same-organization validation protects a boundary but does not settle business authority.”
- “Grant/revoke persistence is audited and versioned, but the normal V8 catalog cannot currently be directly assigned.”
- “The user-facing policy and administration workflow remains proposed.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [Permission grant repository](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionGrantRepository.java)
- [Development provisioning utility](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/DevelopmentPermissionProvisioningService.java)
- [Permission grant repository tests](../../../../backend/src/test/java/com/mockdashboard/backend/authorization/PermissionGrantRepositoryTest.java)
- [Legacy local delegation service](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/DelegationService.java)
- [V8 catalog and scope migration](../../../../backend/src/main/resources/db/migration/V8__permission_scopes_reissue_and_development_catalog.sql)
- [Permission grant schema contract tests](../../../../backend/src/test/java/com/mockdashboard/backend/authorization/PermissionGrantSchemaContractTest.java)
