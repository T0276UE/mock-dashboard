CREATE TABLE permission_definition (
    permission_code VARCHAR(128) PRIMARY KEY,
    resource_type VARCHAR(32) NOT NULL,
    action VARCHAR(32) NOT NULL,
    description VARCHAR(500) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    direct_assignment_allowed BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT permission_definition_resource_action_unique
        UNIQUE (resource_type, action),
    CONSTRAINT permission_definition_permission_code_format
        CHECK (btrim(permission_code) <> ''),
    CONSTRAINT permission_definition_resource_type_format
        CHECK (btrim(resource_type) <> ''),
    CONSTRAINT permission_definition_action_format
        CHECK (btrim(action) <> ''),
    CONSTRAINT permission_definition_description_format
        CHECK (btrim(description) <> '')
);

CREATE INDEX idx_permission_definition_active
    ON permission_definition (is_active)
    WHERE is_active;
