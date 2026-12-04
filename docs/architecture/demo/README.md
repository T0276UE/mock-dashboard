# AIDA Marketplace Architecture Demonstration

## Marketplace business objective

AIDA Marketplace is intended to give business administrators and authorized users one place to discover customers, vehicles, and products, manage access, and support connected-service operations. The checked-out application provides a React experience and partial Spring Boot/PostgreSQL capabilities; several pages remain demo/local-data oriented, and broad protected business APIs and enterprise lifecycle integrations are not complete.

## Executive summary

The architecture separates identity, role classification, explicit customer access, management relationships, direct action permissions, permission resolution, authorization, and enforcement. PostgreSQL supports `user` and `admin`; the frontend also has a legacy `sysadmin` classification. The direct-grant resolver preserves scope and does not expand roles, inherit from managers, or give `ADMIN` an implicit bypass.

The current checkout has controller-level permission-aware integrations for `GET /api/v1/users` and `GET /api/v1/users/{userId}/customers`. Other business routes are mostly blocked by URL-level default-deny rules or are not integrated. This checkout includes uncommitted application and test changes; the documents describe inspected working-tree behavior, not merged or deployed functionality. Repository migrations are not evidence of live database state.

## Recommended business presentation sequence

1. [03 — High-Level Marketplace Business Architecture](business/03-marketplace-business-architecture.md)
2. [04 — Marketplace User Management Tree](business/04-user-management-tree.md)
3. [05 — Marketplace Roles and Permissions Model](business/05-roles-permissions-model.md)
4. [01 — Permissions Engine: Centralized Access Governance](business/01-permissions-engine-business.md)
5. [06 — Effective Permissions Resolver: Business Flow](business/06-effective-permissions-business-flow.md)
6. [12 — End-to-End Marketplace Business Workflow](business/12-end-to-end-marketplace-workflow.md)
7. [10 — Controlled Permission Delegation](business/10-controlled-permission-delegation.md)

## Recommended technical presentation sequence

1. [02 — Permissions Engine: Resolution, Authorization and Enforcement](technical/02-permissions-engine-technical.md)
2. [08 — Spring Security Authorization and Enforcement](technical/08-spring-security-enforcement.md)
3. [09 — Authorization Request Sequence](technical/09-authorization-request-sequence.md)
4. [07 — Effective Permissions Resolver: Technical Flow](technical/07-effective-permissions-resolver-technical.md)
5. [11 — Authorization Database Relationships](database/11-marketplace-authorization-erd.md)
6. [10 — Controlled Permission Delegation](business/10-controlled-permission-delegation.md)

## Diagram files

Each source is a standalone Mermaid diagram; its Markdown companion embeds the same Mermaid block and provides context, requirements, limitations, and repository evidence.

### Primary demonstration diagrams

| Diagram | Mermaid source | Documentation |
|---|---|---|
| 01 — Centralized Access Governance (business) | [Source](business/01-permissions-engine-business.mmd) | [Documentation](business/01-permissions-engine-business.md) |
| 02 — Resolution, Authorization and Enforcement (technical) | [Source](technical/02-permissions-engine-technical.mmd) | [Documentation](technical/02-permissions-engine-technical.md) |

### Supporting architecture diagrams

| Diagram | Mermaid source | Documentation |
|---|---|---|
| 03 — High-Level Marketplace Business Architecture | [Source](business/03-marketplace-business-architecture.mmd) | [Documentation](business/03-marketplace-business-architecture.md) |
| 04 — Marketplace User Management Tree | [Source](business/04-user-management-tree.mmd) | [Documentation](business/04-user-management-tree.md) |
| 05 — Marketplace Roles and Permissions Model | [Source](business/05-roles-permissions-model.mmd) | [Documentation](business/05-roles-permissions-model.md) |
| 06 — Effective Permissions Resolver: Business Flow | [Source](business/06-effective-permissions-business-flow.mmd) | [Documentation](business/06-effective-permissions-business-flow.md) |
| 07 — Effective Permissions Resolver: Technical Flow | [Source](technical/07-effective-permissions-resolver-technical.mmd) | [Documentation](technical/07-effective-permissions-resolver-technical.md) |
| 08 — Spring Security Authorization and Enforcement | [Source](technical/08-spring-security-enforcement.mmd) | [Documentation](technical/08-spring-security-enforcement.md) |
| 09 — Authorization Request Sequence | [Source](technical/09-authorization-request-sequence.mmd) | [Documentation](technical/09-authorization-request-sequence.md) |
| 10 — Controlled Permission Delegation | [Source](business/10-controlled-permission-delegation.mmd) | [Documentation](business/10-controlled-permission-delegation.md) |
| 11 — Authorization Database Relationships | [Source](database/11-marketplace-authorization-erd.mmd) | [Documentation](database/11-marketplace-authorization-erd.md) |
| 12 — End-to-End Marketplace Business Workflow | [Source](business/12-end-to-end-marketplace-workflow.mmd) | [Documentation](business/12-end-to-end-marketplace-workflow.md) |

See the [shareable diagram index](DIAGRAM-INDEX.md) for audiences, implementation status, presentation priority, and export availability. SVG and PNG export folders are currently empty; no rendered exports are being represented as validated deliverables.

## Current implementation status

- React Marketplace pages and navigation exist; some feature content is local or mock data.
- The PostgreSQL development-auth flow uses an internal development identity selector and server session. External Stellantis identity-provider authentication remains future integration.
- Management relationships are stored in versioned JSONB snapshots. They provide hierarchy context and do not propagate customer assignments or action permissions.
- Customer access is explicit user-to-customer assignment. Customer-scoped effective permissions also require an exact matching direct grant and a current assignment.
- The direct resolver supports global, self, organization, and customer scopes. Individual VIN-, vehicle-, and product-level direct permission scopes are not implemented. Global scope is not unrestricted organization-resource access.
- V8 seeds nine active permission definitions with `direct_assignment_allowed = false`. A guarded development-only utility can temporarily enable selected definitions; this is not a user-facing permission-administration workflow.
- Role-derived session permissions and direct effective permissions are separate. The React session contract does not currently return `EffectivePermissionSet`.
- Controller authorization for the two protected reads is explicit; it is not universally invoked by the filter chain. Default-deny routes are not evidence of completed permission-aware enforcement.

## Remaining integration work

- Establish a production authentication and Marketplace identity-resolution path.
- Define and integrate customer, vehicle, product, user-administration, and permission-administration APIs with operation- and resource-scope authorization.
- Align the frontend session/permission contract with the direct effective-permission model.
- Define catalog assignability and expose governed permission administration, rather than relying on development provisioning.
- Establish authoritative customer-to-organization ownership and apply it consistently at resource boundaries.
- Confirm each endpoint's authorization and data-filtering behavior with integration tests and deployment configuration.

## Outstanding business-policy decisions

- Who may grant or revoke each permission, and what independent delegation authority is required?
- Which management relationships permit administration, including same-level, direct-report, and transitive cases?
- Who may assign roles, and do any role-derived capabilities exist in the future model?
- How should role changes, customer-assignment removal, user deactivation, and management-tree changes affect existing grants?
- Is revocation cascading required, and which audit/retention rules apply?
- Which system authoritatively owns customer-to-organization membership?

## Architecture limitations and evidence boundary

No live database state was queried; migration files describe schema intent, not the current database. Web-layer authorization tests use mocked data seams and do not prove deployed behavior. Local-profile method security is not the Postgres enforcement path. Permission grant/revoke persistence is transactional and audited, but it does not itself constitute business-level delegation authorization. Current source and test changes are uncommitted in the inspected working tree; verify their review and deployment status separately.

## Rendering and exports

The repository includes VS Code's built-in Mermaid Markdown preview capability, but command-line Mermaid packages and a standalone Mermaid renderer were not found in the initial environment inspection. SVG/PNG exports have not been generated. Installing an isolated renderer or other tooling requires user approval; no architecture content was sent to an external renderer.
