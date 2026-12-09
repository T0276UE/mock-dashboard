ALTER TABLE app_user
    ADD CONSTRAINT app_user_id_organization_unique UNIQUE (id, organization_id);

ALTER TABLE user_permission_grant
    ADD COLUMN organization_id UUID;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM user_permission_grant grant_row
        JOIN app_user target ON target.id = grant_row.user_id
        JOIN app_user actor ON actor.id = grant_row.granted_by_user_id
        WHERE target.organization_id <> actor.organization_id
    ) THEN
        RAISE EXCEPTION 'Existing permission grants cross organization boundaries';
    END IF;
END;
$$;

UPDATE user_permission_grant grant_row
SET organization_id = target.organization_id
FROM app_user target
WHERE target.id = grant_row.user_id;

ALTER TABLE user_permission_grant
    ALTER COLUMN organization_id SET NOT NULL,
    ADD CONSTRAINT user_permission_grant_grant_org_fk
        FOREIGN KEY (user_id, organization_id)
        REFERENCES app_user (id, organization_id) ON DELETE CASCADE,
    ADD CONSTRAINT user_permission_grant_actor_org_fk
        FOREIGN KEY (granted_by_user_id, organization_id)
        REFERENCES app_user (id, organization_id) ON DELETE RESTRICT,
    ADD CONSTRAINT user_permission_grant_id_org_unique UNIQUE (grant_id, organization_id);

ALTER TABLE permission_audit_event
    ADD CONSTRAINT permission_audit_event_actor_org_fk
        FOREIGN KEY (actor_user_id, organization_id)
        REFERENCES app_user (id, organization_id) ON DELETE RESTRICT,
    ADD CONSTRAINT permission_audit_event_target_org_fk
        FOREIGN KEY (target_user_id, organization_id)
        REFERENCES app_user (id, organization_id) ON DELETE RESTRICT,
    ADD CONSTRAINT permission_audit_event_grant_org_fk
        FOREIGN KEY (grant_id, organization_id)
        REFERENCES user_permission_grant (grant_id, organization_id) ON DELETE RESTRICT;

ALTER TABLE user_permission_grant
    ALTER COLUMN scope_id DROP NOT NULL,
    DROP CONSTRAINT user_permission_grant_scope_type_chk,
    DROP CONSTRAINT user_permission_grant_scope_id_chk,
    ADD CONSTRAINT user_permission_grant_scope_chk CHECK (
        (scope_type IN ('global', 'self') AND scope_id IS NULL)
        OR
        (scope_type IN ('organization', 'customer')
            AND scope_id IS NOT NULL AND btrim(scope_id) <> '')
    ),
    ADD CONSTRAINT user_permission_grant_organization_scope_chk CHECK (
        scope_type <> 'organization'
        OR scope_id ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
    );

ALTER TABLE permission_audit_event
    ALTER COLUMN scope_id DROP NOT NULL,
    DROP CONSTRAINT permission_audit_event_scope_type_chk,
    DROP CONSTRAINT permission_audit_event_scope_id_chk,
    ADD CONSTRAINT permission_audit_event_scope_chk CHECK (
        (scope_type IN ('global', 'self') AND scope_id IS NULL)
        OR
        (scope_type IN ('organization', 'customer')
            AND scope_id IS NOT NULL AND btrim(scope_id) <> '')
    ),
    ADD CONSTRAINT permission_audit_event_organization_scope_chk CHECK (
        scope_type <> 'organization'
        OR scope_id ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
    );

DROP INDEX user_permission_grant_unrevoked_scope_uniq;

CREATE UNIQUE INDEX user_permission_grant_unrevoked_scope_uniq
    ON user_permission_grant (user_id, permission_code, scope_type, scope_id)
    NULLS NOT DISTINCT
    WHERE revoked_at IS NULL;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM permission_definition
        WHERE permission_code NOT IN (
            'dashboard:view',
            'profile:read',
            'profile:update',
            'customers:read',
            'customer-access:read',
            'vehicles:read',
            'vehicles:upload',
            'products:read',
            'users:read'
        )
    ) THEN
        RAISE EXCEPTION 'Permission catalog contains definitions outside the approved development subset';
    END IF;
END;
$$;

INSERT INTO permission_definition (
    permission_code, resource_type, action, description, is_active, direct_assignment_allowed
) VALUES
    ('dashboard:view', 'dashboard', 'view', 'Open the marketplace dashboard', TRUE, FALSE),
    ('profile:read', 'profile', 'read', 'Read the current user profile', TRUE, FALSE),
    ('profile:update', 'profile', 'update', 'Update the current user profile', TRUE, FALSE),
    ('customers:read', 'customers', 'read', 'Read customers in assigned scope', TRUE, FALSE),
    ('customer-access:read', 'customer-access', 'read', 'Read customer assignments', TRUE, FALSE),
    ('vehicles:read', 'vehicles', 'read', 'Read vehicles in assigned scope', TRUE, FALSE),
    ('vehicles:upload', 'vehicles', 'upload', 'Upload and validate vehicle records', TRUE, FALSE),
    ('products:read', 'products', 'read', 'Read the product catalog', TRUE, FALSE),
    ('users:read', 'users', 'read', 'Read organization users', TRUE, FALSE)
ON CONFLICT (permission_code) DO NOTHING;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM (VALUES
            ('dashboard:view', 'dashboard', 'view', 'Open the marketplace dashboard', TRUE, FALSE),
            ('profile:read', 'profile', 'read', 'Read the current user profile', TRUE, FALSE),
            ('profile:update', 'profile', 'update', 'Update the current user profile', TRUE, FALSE),
            ('customers:read', 'customers', 'read', 'Read customers in assigned scope', TRUE, FALSE),
            ('customer-access:read', 'customer-access', 'read', 'Read customer assignments', TRUE, FALSE),
            ('vehicles:read', 'vehicles', 'read', 'Read vehicles in assigned scope', TRUE, FALSE),
            ('vehicles:upload', 'vehicles', 'upload', 'Upload and validate vehicle records', TRUE, FALSE),
            ('products:read', 'products', 'read', 'Read the product catalog', TRUE, FALSE),
            ('users:read', 'users', 'read', 'Read organization users', TRUE, FALSE)
        ) AS expected(permission_code, resource_type, action, description, is_active, direct_assignment_allowed)
        LEFT JOIN permission_definition actual USING (permission_code)
        WHERE actual.permission_code IS NULL
           OR actual.resource_type <> expected.resource_type
           OR actual.action <> expected.action
           OR actual.description <> expected.description
           OR actual.is_active <> expected.is_active
           OR actual.direct_assignment_allowed <> expected.direct_assignment_allowed
    ) THEN
        RAISE EXCEPTION 'Existing development catalog metadata conflicts with the selected permission definitions';
    END IF;
END;
$$;
