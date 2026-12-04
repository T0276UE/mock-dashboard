# Marketplace Roles and Permissions Model

**Audience:** Product owners, business stakeholders, solution architects
**Purpose:** Explain the difference between role-derived session permissions and direct, scoped permissions used by the new authorization path.

## Diagram

```mermaid
%%{init: {"flowchart": {"nodeSpacing": 44, "rankSpacing": 60}, "theme": "base"}}%%
flowchart LR
  subgraph rolemodel["CURRENT ROLE-DERIVED SESSION MODEL"]
    roleuser["USER or ADMIN<br/>PostgreSQL roles"]
    sessionPerms["Legacy role permissions<br/>IdentityService session projection"]
    ui["Frontend session and<br/>navigation visibility"]
    roleuser --> sessionPerms --> ui
  end

  frontendOnly["Legacy sysadmin<br/>frontend classification only"]
  frontendOnly -. "not persisted in PostgreSQL" .-> ui

  subgraph directmodel["DIRECT-GRANT AUTHORIZATION MODEL"]
    users["Two fictional users<br/>same role: USER"]
    grants["Individual direct grants<br/>Illustrative only"]
    catalog["Central catalog<br/>9 active definitions<br/>all direct assignment disabled"]
    scopes["Supported code → scope<br/>global · self · organization · customer"]
    assignment["Current customer assignment<br/>required for customer scope"]
    effective["Effective permissions<br/>retain exact scope"]
    authorize["Authorization evaluation<br/>exact permission + scope"]
    users --> grants
    grants --> effective
    catalog --> effective
    scopes --> effective
    assignment --> effective
    effective --> authorize
  end

  userA["Rae — USER<br/>vehicles:read @ Customer North"]
  userB["Dev — USER<br/>products:read @ global"]
  userA -. "hypothetical direct grants" .-> grants
  userB -. "hypothetical direct grants" .-> grants

  catalogDetails["global: dashboard:view, products:read<br/>self: profile:read, profile:update<br/>organization: customer-access:read, users:read<br/>customer: customers:read, vehicles:read, vehicles:upload"]
  scopes -. "catalog mapping" .-> catalogDetails

  constraint["ADMIN alone is not a bypass.<br/>No role expansion or manager inheritance."]
  constraint -. "authorization boundary" .-> authorize
  assignability["Normal grants are rejected today<br/>until assignment policy enables definitions"]
  catalog -. "V8 default: direct_assignment_allowed = false;<br/>selected dev-only overrides are temporary" .-> assignability

  classDef navy fill:#173C65,color:#FFFFFF,stroke:#173C65,stroke-width:2px;
  classDef blue fill:#DBEAFE,color:#173C65,stroke:#4777A8,stroke-width:1.5px;
  classDef green fill:#DCEEE7,color:#173C65,stroke:#388269,stroke-width:2px;
  classDef amber fill:#FFF3DD,color:#173C65,stroke:#C58B2A,stroke-width:1.5px;
  classDef purple fill:#EDE9FE,color:#35256F,stroke:#806AC2,stroke-width:1.5px;
  classDef red fill:#FEE2E2,color:#7F1D1D,stroke:#C24141,stroke-width:2px;
  classDef gray fill:#F1F5F9,color:#334155,stroke:#94A3B8,stroke-dasharray:4 3;

  class roleuser,sessionPerms,ui,users,userA,userB blue;
  class grants,catalog,scopes,assignment,effective green;
  class authorize,assignability amber;
  class frontendOnly gray;
  class catalogDetails purple;
  class constraint red;

  style rolemodel fill:#EFF6FF,stroke:#4777A8,stroke-width:2px
  style directmodel fill:#F0FDF4,stroke:#388269,stroke-width:2px
```

## Major blocks and flow

The upper path is the current role-derived session model: PostgreSQL `user`/`admin` roles produce legacy session permissions used by frontend route visibility. The lower path is the distinct direct-grant model: individual grants, catalog definition, exact supported scope, and customer assignment produce effective permissions that a backend authorization check can evaluate.

## Requirements and example

Rae and Dev both have role `USER`, yet the intended direct-grant model can express different access: `vehicles:read` for Customer North versus `products:read` at global scope. These are hypothetical examples only: V8 marks all nine definitions non-assignable, so normal repository grant operations reject them. A separate opt-in non-web development utility can temporarily enable selected flags for controlled test provisioning; it is not user-facing administration, and it was not run for this review.

The exact catalog-to-scope map shown is current development policy:

| Scope | Codes |
|---|---|
| Global | `dashboard:view`, `products:read` |
| Self | `profile:read`, `profile:update` |
| Organization | `customer-access:read`, `users:read` |
| Customer | `customers:read`, `vehicles:read`, `vehicles:upload` |

Customer-scoped access also requires a current explicit customer assignment. There is no vehicle/VIN/product-level direct scope. In particular, `products:read` is global rather than product-specific.

## Current implementation versus intended behavior

The direct resolver checks direct grants only; it does not expand roles, inherit from managers, or treat `ADMIN` as an automatic bypass. The legacy session contract remains role-derived and is not populated by the new resolver. The frontend’s legacy `sysadmin` classification is not persisted as a PostgreSQL role.

## Outstanding decisions and limitations

V8 marks all nine catalog rows `direct_assignment_allowed = false`; a guarded non-web development utility can temporarily override selected flags for controlled scenarios, but no user-facing API does so. Approve which definitions become assignable and who may grant/revoke them. Clarify role use in user-facing session behavior and align the frontend permission vocabulary before integrating direct effective permissions.

## Presentation talking points

- “A role is a broad classification; the direct grant captures an action and scope.”
- “Two users with the same role can have different effective direct permissions.”
- “That is the intended model, but the current catalog blocks normal direct assignment.”
- “Customer scope needs both assignment and permission; ADMIN is not a bypass.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [Role-derived session projection](../../../../backend/src/main/java/com/mockdashboard/backend/identity/IdentityService.java)
- [Frontend roles and permission defaults](../../../../src/features/management/components/rolePermissions.ts)
- [Permission scope policy](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PermissionAuthorizationService.java)
- [V8 catalog and scope migration](../../../../backend/src/main/resources/db/migration/V8__permission_scopes_reissue_and_development_catalog.sql)
- [Permission resolver](../../../../backend/src/main/java/com/mockdashboard/backend/authorization/PostgresEffectivePermissionsResolver.java)
