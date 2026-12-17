DO $fixture$

DECLARE

    org_id CONSTANT UUID :=

        '11111111-1111-1111-1111-111111111111';

    target_tree_id CONSTANT UUID :=

        '22222222-2222-2222-2222-222222222222';

    root_id CONSTANT UUID :=

        'ae2f060b-ab1a-8101-431a-248ba3ff43e0';

    test_admin CONSTANT UUID :=

        'f1000000-0000-4000-8000-000000000001';

    test_manager CONSTANT UUID :=

        'f1000000-0000-4000-8000-000000000002';

    test_direct CONSTANT UUID :=

        'f1000000-0000-4000-8000-000000000003';

    test_transitive CONSTANT UUID :=

        'f1000000-0000-4000-8000-000000000004';

    test_unrelated CONSTANT UUID :=

        'f1000000-0000-4000-8000-000000000005';

    test_suspended CONSTANT UUID :=

        'f1000000-0000-4000-8000-000000000006';

    fixture_ids UUID[] := ARRAY[

        test_admin,

        test_manager,

        test_direct,

        test_transitive,

        test_unrelated,

        test_suspended

    ];

    old_version BIGINT;

    old_schema_version INTEGER;

    old_structure JSONB;

    new_structure JSONB;

    fixture_relationships JSONB;

    affected_rows INTEGER;

BEGIN

    -- 1. Check the expected database name.

    -- Branch identity must also be verified in Neon.

    IF current_database() <> 'neondb' THEN

        RAISE EXCEPTION 'Unexpected database';

    END IF;

    -- 2. Lock and verify the original tree.

    SELECT h.current_version

    INTO STRICT old_version

    FROM public.management_tree_head h

    WHERE h.tree_id = target_tree_id

      AND h.organization_id = org_id

    FOR UPDATE;

    IF old_version <> 5 THEN

        RAISE EXCEPTION

            'Expected tree version 5, found %',

            old_version;

    END IF;

    SELECT s.structure, s.schema_version

    INTO STRICT old_structure, old_schema_version

    FROM public.management_tree_snapshot s

    WHERE s.tree_id = target_tree_id

      AND s.version = old_version;

    IF jsonb_typeof(

        old_structure -> 'managerByUser'

    ) IS DISTINCT FROM 'object' THEN

        RAISE EXCEPTION 'Invalid management tree';

    END IF;

    -- 3. Verify existing active root administrator.

    IF NOT EXISTS (

        SELECT 1

        FROM public.app_user u

        JOIN public.user_roles r

            ON r.userid = u.id

        WHERE u.id = root_id

          AND u.organization_id = org_id

          AND u.status = 'ACTIVE'

          AND r.role = 'admin'

    ) THEN

        RAISE EXCEPTION 'Invalid root administrator';

    END IF;

    IF (

        old_structure -> 'managerByUser'

        -> (root_id::text)

    ) IS DISTINCT FROM 'null'::jsonb THEN

        RAISE EXCEPTION 'Expected root relationship';

    END IF;

    -- 4. Prevent duplicate fixture creation.

    IF EXISTS (

        SELECT 1

        FROM public.app_user

        WHERE id = ANY(fixture_ids)

    ) THEN

        RAISE EXCEPTION

            'One or more test users already exist';

    END IF;

    IF (old_structure -> 'managerByUser') ?| ARRAY(

        SELECT x::text

        FROM unnest(fixture_ids) AS t(x)

    ) THEN

        RAISE EXCEPTION

            'Fixture hierarchy already exists';

    END IF;

    -- 5. Verify clean permissions baseline.

    IF EXISTS (

        SELECT 1 FROM public.user_permission_grant

    ) OR EXISTS (

        SELECT 1 FROM public.user_permission_state

    ) OR EXISTS (

        SELECT 1 FROM public.permission_audit_event

    ) THEN

        RAISE EXCEPTION

            'Permission baseline is no longer empty';

    END IF;

    -- 6. Verify selected customers already exist

    -- in the test organization's assignments.

    IF (

        SELECT COUNT(DISTINCT ca.customer_id)

        FROM public.customer_access ca

        JOIN public.app_user u

            ON u.id = ca.user_id

        WHERE u.organization_id = org_id

          AND ca.customer_id IN (

              'CUST-000208',

              'CUST-000311'

          )

    ) <> 2 THEN

        RAISE EXCEPTION

            'Expected test customer IDs not found';

    END IF;

    -- 7. Create synthetic test users.

    INSERT INTO public.app_user (

        id,

        organization_id,

        display_name,

        email,

        status

    )

    VALUES

    (

        test_admin,

        org_id,

        'Auth Test Admin',

        'auth-test.admin@example.com',

        'ACTIVE'

    ),

    (

        test_manager,

        org_id,

        'Auth Test Manager',

        'auth-test.manager@example.com',

        'ACTIVE'

    ),

    (

        test_direct,

        org_id,

        'Auth Test Direct',

        'auth-test.direct@example.com',

        'ACTIVE'

    ),

    (

        test_transitive,

        org_id,

        'Auth Test Transitive',

        'auth-test.transitive@example.com',

        'ACTIVE'

    ),

    (

        test_unrelated,

        org_id,

        'Auth Test Unrelated',

        'auth-test.unrelated@example.com',

        'ACTIVE'

    ),

    (

        test_suspended,

        org_id,

        'Auth Test Suspended',

        'auth-test.suspended@example.com',

        'SUSPENDED'

    );

    -- 8. Assign roles.

    INSERT INTO public.user_roles (

        userid,

        role

    )

    VALUES

        (test_admin, 'admin'),

        (test_manager, 'user'),

        (test_direct, 'user'),

        (test_transitive, 'user'),

        (test_unrelated, 'user'),

        (test_suspended, 'user');

    -- 9. Create development identity mappings,

    -- following the V3 seed convention.

    INSERT INTO public.external_identity (

        issuer,

        subject,

        user_id

    )

    SELECT

        'demo-local',

        split_part(u.email, '@', 1),
u.id

    FROM public.app_user u

    WHERE u.id = ANY(fixture_ids);

    -- 10. Add test customer assignments.

    INSERT INTO public.customer_access (

        user_id,

        customer_id,

        granted_by

    )

    VALUES

        (

            test_manager,

            'CUST-000208',

            test_admin

        ),

        (

            test_direct,

            'CUST-000208',

            test_admin

        ),

        (

            test_transitive,

            'CUST-000311',

            test_admin

        ),

        (

            test_unrelated,

            'CUST-000208',

            test_admin

        );

    -- 11. Build the test reporting relationships.

    fixture_relationships := jsonb_build_object(

        test_admin::text,

        root_id::text,

        test_manager::text,

        test_admin::text,

        test_direct::text,

        test_manager::text,

        test_transitive::text,

        test_direct::text,

        test_unrelated::text,

        test_admin::text,

        test_suspended::text,

        test_manager::text

    );

    -- 12. Preserve the existing tree and append

    -- the new relationships.

    new_structure := jsonb_set(

        old_structure,

        '{managerByUser}',

        (old_structure -> 'managerByUser')

            || fixture_relationships,

        false

    );

    -- 13. Publish a new fixture snapshot.

    INSERT INTO public.management_tree_snapshot (

        tree_id,

        version,

        structure,

        schema_version,

        created_by,

        reason,

        restored_from_version

    )

    VALUES (

        target_tree_id,

        old_version + 1,

        new_structure,

        old_schema_version,

        test_admin,

        'Authorization regression test fixture',

        NULL

    );

    -- 14. Update the current snapshot pointer.

    UPDATE public.management_tree_head

    SET current_version = old_version + 1,

        updated_at = now()

    WHERE tree_id = target_tree_id

      AND organization_id = org_id

      AND current_version = old_version;

    GET DIAGNOSTICS affected_rows = ROW_COUNT;

    IF affected_rows <> 1 THEN

        RAISE EXCEPTION

            'Failed to advance tree version';

    END IF;

    RAISE NOTICE

        'Six authorization test users created';

    RAISE NOTICE

        'Management tree version: %',

        old_version + 1;

END;

$fixture$;
 