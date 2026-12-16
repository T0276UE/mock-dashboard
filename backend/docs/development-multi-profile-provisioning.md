# Development multi-profile permission setup

This workflow is only for the designated Neon testing branch. It does not run
during normal web startup and does not add permission grants through Flyway.

The guarded runner creates four test profiles:

| User | Role | Test profile |
| --- | --- | --- |
| Alice Patel | `admin` | Full administrator and grant actor |
| Bob Stone | `user` | Customer-scoped vehicle reader/uploader |
| Eva Martinez | `user` | Manager with user visibility and customer-access updates |
| Jade Ellenberger | `user` | Restricted dashboard/profile/product reader |

Alice, Bob, and Eva must have existing customer assignments. Jade must have no
customer assignments. None of the four users may already have active grants for
the selected development permission catalog.

## Provision

Use the direct, unpooled Neon test-branch JDBC URL. Replace every placeholder
with the value returned by the runner's existing `inspect` action.

```bash
mvn -f backend/pom.xml spring-boot:run \
  -Dspring-boot.run.profiles=postgres,development-auth \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none \
--spring.flyway.enabled=false \
--authorization.development-provisioning.enabled=true \
--authorization.development-provisioning.action=provision-demo-profiles \
--authorization.development-provisioning.alice-user-id=<ALICE_UUID> \
--authorization.development-provisioning.bob-user-id=<BOB_UUID> \
--authorization.development-provisioning.eva-user-id=<EVA_UUID> \
--authorization.development-provisioning.jade-user-id=<JADE_UUID>"
```

`EXPECTED_NEON_TEST_HOST` must exactly match the direct test-branch host. The
runner rejects pooled hosts, non-SSL connections, production profiles, and web
application startup. It prints a snapshot UUID after successful provisioning.

## Cleanup

Retain the snapshot UUID printed by the provision command:

```bash
mvn -f backend/pom.xml spring-boot:run \
  -Dspring-boot.run.profiles=postgres,development-auth \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none \
--spring.flyway.enabled=false \
--authorization.development-provisioning.enabled=true \
--authorization.development-provisioning.action=cleanup-demo-profiles \
--authorization.development-provisioning.snapshot-id=<SNAPSHOT_UUID>"
```

Cleanup revokes only grants recorded in the audited snapshot, restores catalog
assignment flags when safe, and restores the four original roles. Snapshot files
remain under `backend/.development-provisioning/` for review and are git-ignored.
