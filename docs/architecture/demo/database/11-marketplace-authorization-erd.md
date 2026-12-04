# Marketplace Authorization Database Relationships

**Audience:** Solution architects, developers, and data architects
**Purpose:** Document migration-defined authorization and identity tables, physical relational constraints, and intentionally non-relational JSONB/customer references.

## Diagram

```mermaid
%%{init: {"theme": "base", "themeVariables": {"primaryColor": "#DBEAFE", "primaryTextColor": "#173C65", "primaryBorderColor": "#173C65", "lineColor": "#64748B", "secondaryColor": "#F1F5F9", "tertiaryColor": "#EDE9FE"}}}%%
erDiagram
  ORGANIZATION {
    UUID id PK
    TEXT name
    TIMESTAMPTZ created_at
  }
  APP_USER {
    UUID id PK
    UUID organization_id FK
    TEXT display_name
    TEXT email
    TEXT status
    TIMESTAMPTZ created_at
  }
  EXTERNAL_IDENTITY {
    TEXT issuer PK
    TEXT subject PK
    UUID user_id FK
    TIMESTAMPTZ created_at
  }
  USER_ROLES {
    UUID userid PK, FK
    TEXT role
  }
  CUSTOMER_ACCESS {
    UUID user_id PK, FK
    TEXT customer_id PK
    UUID granted_by FK
    TIMESTAMPTZ granted_at
  }
  LOCAL_VIN_ACCESS {
    TEXT vehicle_id PK
    TEXT customer_id
    JSONB pending_customer_id
    TEXT vin
    UUID uploader_user_id FK
    TIMESTAMPTZ event_timestamp
  }
  MANAGEMENT_TREE_HEAD {
    UUID tree_id PK
    UUID organization_id FK, UK
    BIGINT current_version
    TIMESTAMPTZ updated_at
  }
  MANAGEMENT_TREE_SNAPSHOT {
    UUID tree_id PK, FK
    BIGINT version PK
    JSONB structure
    INTEGER schema_version
    UUID created_by FK
    TEXT reason
    BIGINT restored_from_version
    TIMESTAMPTZ created_at
  }
  PERMISSION_DEFINITION {
    VARCHAR permission_code PK
    VARCHAR resource_type
    VARCHAR action
    BOOLEAN is_active
    BOOLEAN direct_assignment_allowed
  }
  USER_PERMISSION_STATE {
    UUID user_id PK, FK
    BIGINT version
    UUID updated_by FK
    TIMESTAMPTZ updated_at
  }
  USER_PERMISSION_GRANT {
    BIGINT grant_id PK
    UUID user_id FK
    UUID organization_id
    VARCHAR permission_code FK
    VARCHAR scope_type
    TEXT scope_id
    UUID granted_by_user_id FK
    UUID revoked_by_user_id FK
    TIMESTAMPTZ granted_at
    TIMESTAMPTZ expires_at
    TIMESTAMPTZ revoked_at
  }
  PERMISSION_AUDIT_EVENT {
    BIGINT event_id PK
    UUID organization_id FK
    BIGINT grant_id FK
    UUID actor_user_id FK
    UUID target_user_id FK
    VARCHAR permission_code FK
    VARCHAR operation
    VARCHAR scope_type
    TEXT scope_id
    BIGINT state_version
    TIMESTAMPTZ occurred_at
  }

  ORGANIZATION ||--o{ APP_USER : contains
  ORGANIZATION ||--o| MANAGEMENT_TREE_HEAD : owns
  MANAGEMENT_TREE_HEAD ||--o{ MANAGEMENT_TREE_SNAPSHOT : versions
  APP_USER ||--o{ MANAGEMENT_TREE_SNAPSHOT : created_by
  APP_USER ||--o{ EXTERNAL_IDENTITY : maps
  APP_USER ||--o| USER_ROLES : classifies
  APP_USER ||--o{ CUSTOMER_ACCESS : assigned
  APP_USER o|--o{ CUSTOMER_ACCESS : granted_by
  APP_USER o|--o{ LOCAL_VIN_ACCESS : uploaded_by
  APP_USER ||--o| USER_PERMISSION_STATE : versions
  APP_USER o|--o{ USER_PERMISSION_STATE : updated_by
  APP_USER ||--o{ USER_PERMISSION_GRANT : target_user
  APP_USER ||--o{ USER_PERMISSION_GRANT : granting_actor
  APP_USER o|--o{ USER_PERMISSION_GRANT : revoking_actor
  PERMISSION_DEFINITION ||--o{ USER_PERMISSION_GRANT : defines
  ORGANIZATION ||--o{ PERMISSION_AUDIT_EVENT : scopes
  APP_USER ||--o{ PERMISSION_AUDIT_EVENT : actor
  APP_USER ||--o{ PERMISSION_AUDIT_EVENT : target
  USER_PERMISSION_GRANT ||--o{ PERMISSION_AUDIT_EVENT : records
  PERMISSION_DEFINITION ||--o{ PERMISSION_AUDIT_EVENT : identifies
```

## Major architectural blocks

- **Identity:** `organization` owns `app_user` rows. `user_roles` holds one current `user`/`admin` classification per represented user. `external_identity` maps an `(issuer, subject)` pair to a Marketplace user; the table does not itself implement provider authentication.
- **Customer and local vehicle access:** `customer_access` stores explicit `(user_id, customer_id)` assignments. `local_vin_access` stores vehicle/VIN data and an optional uploader reference. Customer IDs in these tables are text values, not foreign keys to an authoritative customer-owner table.
- **Management tree:** `management_tree_head` has a unique organization reference; snapshots are keyed by `(tree_id, version)` and carry a JSONB `structure`. The snapshot's `created_by` is a real foreign key. Manager-to-user relationships inside JSONB are not relational foreign keys.
- **Permission catalog and lifecycle:** `permission_definition` is unique by both permission code and `(resource_type, action)`. `user_permission_grant` stores a target, grantor, permission, scope, expiration and soft-revocation timestamps. `user_permission_state` holds the target's permission version.
- **Audit:** `permission_audit_event` references organization, grant, actor, target, and permission definition. Database triggers reject audit-row update/delete/truncate.

## Data flow explanation

The identity and organization rows provide the foreign-key boundary for users and grant actors/targets. A grant references its catalog entry and preserves a scope plus lifecycle timestamps; the resolver joins those definitions and reads the user's separate state version. Grant or revoke operations update the grant state transactionally, advance the version, and append an audit event. The ERD shows this relational persistence only; it does not imply that every downstream operation or grant-administration API is integrated.

## Relationship and lifecycle details

### Keys, foreign keys, and cardinality

- Each `app_user` references one organization; an organization can have many users. V8 adds `UNIQUE (app_user.id, organization_id)` for composite same-organization constraints.
- A management-tree head has one organization (unique `organization_id`); an organization may have no head or one head. A head can have snapshots keyed by tree and version. `current_version` is not a foreign key to a snapshot version; the publish function coordinates the head and appended snapshot.
- Each customer assignment belongs to one user and is unique by `(user_id, customer_id)`. The `customer_id` itself has no customer-table FK or authoritative owner relationship.
- A permission state row is optional and unique per user. Resolver reads return version `0` when no state row exists.
- A permission grant references its target, catalog definition, grant actor, and optional revoking actor. V8 adds same-organization composite FKs for grant target and actor, plus `(grant_id, organization_id)` uniqueness used by audit references.
- V8 adds a partial unique index for unrevoked grants on `(user_id, permission_code, scope_type, scope_id)` with null scopes treated as equal. Revocation preserves the grant row, enabling a later grant at the same scope.
- Permission state increments under a row lock and expected-version check. Grant/revoke persistence writes a corresponding audit event; audit rows are append-only and reference grant and actor/target within the same organization.

### Scope and deletion boundaries

V8 permits `global` and `self` scopes only with a null `scope_id`; `organization` and `customer` scopes require a nonblank ID. Organization scopes must have UUID shape; resolver/application policy requires a match to the user's organization. Customer scope has no relational FK to a customer owner and is checked against current user assignments in application logic.

The grant target FK cascades on user deletion, but audit references use restrictive FKs, and grant definitions cannot be deleted while referenced. A revocation operation is a timestamped update, not row deletion. The append-only audit policy is protected by triggers.

`management_tree_snapshot.structure` is a JSONB document, so its embedded manager relationships do not create relational FK constraints or automatically propagate roles, assignments, or permissions.

## Requirements and illustrative scenario

An organization may contain multiple users and one management-tree head; a user may have a role row, permission state row, direct grants, customer assignments, and external-identity mappings. A grant's `organization_id` is constrained to agree with its target and granting actor. A text customer ID in `customer_access` or `local_vin_access` is not evidence that the customer belongs to that organization.

No example customer IDs, VIN values, credentials, or live records are shown. The diagram describes migration-defined schema, not the current contents of a deployed database.

## Current implementation versus intended behavior

The listed tables and constraints are present in Flyway migrations V1, V2, V4, V6, V7 and V8. V8 seeds direct assignment as disabled; a separate development-only provisioning utility can temporarily change selected flags and restore them during guarded cleanup. The diagram reflects migration defaults and checked-out code, not verified live database state. Normal Flyway startup is disabled in checked-in configuration, and this work did not connect to a database or apply migrations.

## Outstanding decisions and limitations

- Establish authoritative customer-to-organization ownership and enforce it on assignment and resource access.
- Decide external identity-provider integration; mapping schema alone does not authenticate a principal.
- Retain JSONB tree relationships as distinct from relational authorization constraints; no permission inheritance is implied.
- Confirm migration state independently in each deployed environment before treating this schema as live.

## Presentation talking points

- “Identity and grant tables use real foreign keys, while customer IDs have no authoritative owner relation.”
- “Management relationships live inside versioned JSONB snapshots, not a relational user-manager FK.”
- “Grant revocation is soft state, permission state is versioned, and audit history is append-only.”
- “The ERD documents migration intent; it is not a live database inspection.”

## Repository evidence

- [Architecture baseline](../00-architecture-baseline.md)
- [V1 identity and management-tree schema](../../../../backend/src/main/resources/db/migration/V1__identity_hierarchy_baseline.sql)
- [V2 external identity and snapshot publication](../../../../backend/src/main/resources/db/migration/V2__external_identity_and_snapshot_publish_function.sql)
- [V4 roles, customer assignments, and local VIN schema](../../../../backend/src/main/resources/db/migration/V4__roles_and_neon_access_tables.sql)
- [V6 permission catalog schema](../../../../backend/src/main/resources/db/migration/V6__permission_catalog.sql)
- [V7 permission grant, state, and audit schema](../../../../backend/src/main/resources/db/migration/V7__permission_grant_foundation.sql)
- [V8 organization constraints and supported scopes](../../../../backend/src/main/resources/db/migration/V8__permission_scopes_reissue_and_development_catalog.sql)
- [Permission grant schema contract tests](../../../../backend/src/test/java/com/mockdashboard/backend/authorization/PermissionGrantSchemaContractTest.java)
