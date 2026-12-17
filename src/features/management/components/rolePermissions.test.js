import { test } from 'vitest';
import assert from 'node:assert/strict';

import {
  ROLE_OPTIONS,
  normalizeRole,
  getRoleLabel,
  canAssignRole,
  canEditUserAccess,
  getAccessNotice,
  userCanManageCustomer,
  userCanViewCustomer,
  userCanViewVehicle,
} from './rolePermissions.ts';
import { PERMISSIONS } from '../../../navigation/permissions.ts';

test('role options are exposed as valid admin roles', () => {
  assert.deepEqual(ROLE_OPTIONS, ['user', 'admin']);
});

test('role labels and normalization are stable', () => {
  assert.equal(normalizeRole('SysAdmin'), 'user');
  assert.equal(normalizeRole('admin '), 'admin');
  assert.equal(getRoleLabel('admin'), 'Administrator');
  assert.equal(getRoleLabel('unsupported'), 'User');
});

test('update authority comes from explicit permissions, not role names', () => {
  assert.equal(
    canEditUserAccess(
      { user_id: 'USR-002', role: 'user', permissions: [PERMISSIONS.customerAccessUpdate] },
      { user_id: 'USR-003', role: 'user' },
    ),
    true,
  );
  assert.equal(
    canEditUserAccess({ user_id: 'USR-001', role: 'admin', permissions: [] }, { user_id: 'USR-003', role: 'user' }),
    false,
  );
});

test('self-editing remains unavailable and role changes need their own permission', () => {
  assert.equal(
    canEditUserAccess(
      { user_id: 'USR-002', role: 'user', permissions: [PERMISSIONS.usersRoleUpdate] },
      { user_id: 'USR-002', role: 'user' },
    ),
    false,
  );
  assert.equal(canAssignRole(
    { user_id: 'USR-001', role: 'admin', permissions: [PERMISSIONS.customerAccessUpdate] },
    { user_id: 'USR-002', role: 'user' },
    'admin',
  ), false);
  assert.equal(canAssignRole(
    { user_id: 'USR-001', role: 'user', permissions: [PERMISSIONS.usersRoleUpdate] },
    { user_id: 'USR-002', role: 'user' },
    'admin',
  ), false);
  assert.equal(canAssignRole(
    { user_id: 'USR-001', role: 'user', permissions: [PERMISSIONS.usersRoleUpdate] },
    { user_id: 'USR-002', role: 'admin' },
    'user',
  ), true);
  assert.equal(canAssignRole(
    { user_id: 'USR-001', role: 'user', permissions: [PERMISSIONS.usersRoleUpdate] },
    { user_id: 'USR-002', role: 'user' },
    'unsupported',
  ), false);
});

test('access notices explain missing selection, self-editing, and missing grants', () => {
  const actor = { user_id: 'USR-001', role: 'user', permissions: [] };
  const target = { user_id: 'USR-002', role: 'user' };

  assert.equal(getAccessNotice(null, target), 'Select a user to manage access.');
  assert.equal(getAccessNotice(actor, actor), 'You cannot edit your own permissions.');
  assert.equal(getAccessNotice(actor, target), 'Your session does not include a permission that can update this user.');
  assert.equal(
    getAccessNotice({ ...actor, permissions: [PERMISSIONS.customerAccessUpdate] }, target),
    null,
  );
});

test('customer and vehicle visibility requires permission and assignment scope', () => {
  const actor = {
    user_id: 'USR-001',
    role: 'user',
    permissions: [PERMISSIONS.customersRead, PERMISSIONS.vehiclesRead, PERMISSIONS.customerAccessUpdate],
    managed_customer_ids: ['CUST-001'],
  };

  assert.equal(userCanViewCustomer(actor, 'CUST-001'), true);
  assert.equal(userCanViewCustomer(actor, 'CUST-002'), false);
  assert.equal(userCanViewVehicle(actor, 'CUST-001'), true);
  assert.equal(userCanManageCustomer(actor, 'CUST-001'), true);
  assert.equal(userCanViewCustomer({ ...actor, permissions: [] }, 'CUST-001'), false);
  assert.equal(userCanViewCustomer(null, 'CUST-001'), false);
  assert.equal(userCanManageCustomer(actor, null), false);
  assert.equal(userCanViewVehicle(actor, undefined), false);
});
