import { describe, expect, it } from 'vitest';
import { can, type MarketplaceAction, type MarketplaceResource } from '../../authorization/policy';
import { PERMISSIONS } from '../../navigation/permissions';
import { makeSessionUser } from '../fixtures/users';

describe('can(user, action, resource)', () => {
  const user = makeSessionUser({
    permissions: Object.values(PERMISSIONS),
    managed_customer_ids: ['CUST-ALLOWED'],
  });

  const cases: Array<{
    name: string;
    action: MarketplaceAction;
    resource: MarketplaceResource;
    expected: boolean;
  }> = [
    { name: 'reads own profile', action: 'read', resource: { kind: 'profile', ownerUserId: user.user_id }, expected: true },
    { name: 'updates own profile', action: 'update', resource: { kind: 'profile', ownerUserId: user.user_id }, expected: true },
    { name: 'cannot read another profile', action: 'read', resource: { kind: 'profile', ownerUserId: 'other' }, expected: false },
    { name: 'reads assigned customer', action: 'read', resource: { kind: 'customer', customerId: 'CUST-ALLOWED' }, expected: true },
    { name: 'cannot read unassigned customer', action: 'read', resource: { kind: 'customer', customerId: 'CUST-DENIED' }, expected: false },
    { name: 'manages assigned customer access', action: 'manage-access', resource: { kind: 'customer', customerId: 'CUST-ALLOWED' }, expected: true },
    { name: 'reads vehicle in customer scope', action: 'read', resource: { kind: 'vehicle', customerId: 'CUST-ALLOWED' }, expected: true },
    { name: 'uploads vehicle in customer scope', action: 'upload', resource: { kind: 'vehicle', customerId: 'CUST-ALLOWED' }, expected: true },
    { name: 'cannot upload outside customer scope', action: 'upload', resource: { kind: 'vehicle', customerId: 'CUST-DENIED' }, expected: false },
    { name: 'reads hierarchy', action: 'read', resource: { kind: 'hierarchy' }, expected: true },
    { name: 'updates direct-report role', action: 'update-role', resource: { kind: 'hierarchy', targetUserId: 'report', relationship: 'direct-report' }, expected: true },
    { name: 'updates descendant manager', action: 'update-manager', resource: { kind: 'hierarchy', targetUserId: 'descendant', relationship: 'transitive-descendant' }, expected: true },
    { name: 'cannot update self hierarchy', action: 'update-manager', resource: { kind: 'hierarchy', targetUserId: user.user_id, relationship: 'self' }, expected: false },
    { name: 'cannot update a peer', action: 'update-role', resource: { kind: 'hierarchy', targetUserId: 'peer', relationship: 'peer' }, expected: false },
    { name: 'rejects unsupported profile actions', action: 'upload', resource: { kind: 'profile', ownerUserId: user.user_id }, expected: false },
    { name: 'rejects unsupported customer actions', action: 'update', resource: { kind: 'customer', customerId: 'CUST-ALLOWED' }, expected: false },
    { name: 'rejects unsupported vehicle actions', action: 'manage-access', resource: { kind: 'vehicle', customerId: 'CUST-ALLOWED' }, expected: false },
    { name: 'rejects unsupported hierarchy actions', action: 'upload', resource: { kind: 'hierarchy', targetUserId: 'report', relationship: 'direct-report' }, expected: false },
    { name: 'rejects hierarchy updates without a target', action: 'update-role', resource: { kind: 'hierarchy', relationship: 'direct-report' }, expected: false },
  ];

  it.each(cases)('$name', ({ action, resource, expected }) => {
    expect(can(user, action, resource)).toBe(expected);
  });

  it.each([
    ['profile:read', 'read', { kind: 'profile', ownerUserId: user.user_id }],
    ['profile:update', 'update', { kind: 'profile', ownerUserId: user.user_id }],
    ['customers:read', 'read', { kind: 'customer', customerId: 'CUST-ALLOWED' }],
    ['customer-access:update', 'manage-access', { kind: 'customer', customerId: 'CUST-ALLOWED' }],
    ['vehicles:read', 'read', { kind: 'vehicle', customerId: 'CUST-ALLOWED' }],
    ['vehicles:upload', 'upload', { kind: 'vehicle', customerId: 'CUST-ALLOWED' }],
    ['users:read', 'read', { kind: 'hierarchy' }],
    ['users:role:update', 'update-role', { kind: 'hierarchy', targetUserId: 'report', relationship: 'direct-report' }],
    ['users:manager:update', 'update-manager', { kind: 'hierarchy', targetUserId: 'report', relationship: 'direct-report' }],
  ] as const)('denies %s when the exact grant is missing', (permission, action, resource) => {
    const withoutPermission = {
      ...user,
      permissions: user.permissions.filter((candidate) => candidate !== permission),
    };
    expect(can(withoutPermission, action, resource)).toBe(false);
  });

  it('denies every action without an authenticated subject', () => {
    expect(can(null, 'read', { kind: 'profile', ownerUserId: user.user_id })).toBe(false);
  });
});
