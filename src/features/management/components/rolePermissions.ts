import type { Role } from '../../../navigation/types';
import { hasPermission, PERMISSIONS } from '../../../navigation/permissions.ts';
import { can } from '../../../authorization/policy';

export interface AccessActor {
  user_id: string;
  role: Role;
  manager_user_id?: string | null;
  managed_customer_ids?: string[];
  permissions?: string[];
}

export interface AccessTarget {
  user_id: string;
  role: Role;
  manager_user_id?: string | null;
  managed_customer_ids?: string[];
  permissions?: string[];
}

export const ROLE_OPTIONS: Role[] = ['user', 'admin'];

export const ROLE_LABELS: Record<Role, string> = {
  user: 'User',
  admin: 'Administrator',
};

export function canEditUserAccess(actor: AccessActor | null | undefined, target: AccessTarget | null | undefined): boolean {
  if (!actor || !target) return false;
  if (actor.user_id === target.user_id) return false;

  return [
    PERMISSIONS.customerAccessUpdate,
    PERMISSIONS.usersRoleUpdate,
    PERMISSIONS.usersManagerUpdate,
  ].some((permission) => hasPermission(actor.permissions, permission));
}

export function canAssignRole(actor: AccessActor | null | undefined, target: AccessTarget | null | undefined, nextRole: Role): boolean {
  if (!canEditUserAccess(actor, target)) return false;
  if (!actor || !target || !ROLE_OPTIONS.includes(nextRole)) return false;
  if (!hasPermission(actor.permissions, PERMISSIONS.usersRoleUpdate)) return false;
  return nextRole === target.role || (target.role === 'admin' && nextRole === 'user');
}

export function getAccessNotice(actor: AccessActor | null | undefined, target: AccessTarget | null | undefined): string | null {
  if (!actor || !target) return 'Select a user to manage access.';
  if (actor.user_id === target.user_id) return 'You cannot edit your own permissions.';
  if (!canEditUserAccess(actor, target)) return 'Your session does not include a permission that can update this user.';
  return null;
}

export function normalizeRole(value: string): Role {
  const normalized = value.trim().toLowerCase();
  if (normalized === 'admin') return 'admin';
  return 'user';
}

export function getRoleLabel(role: Role): string {
  return ROLE_LABELS[role] ?? ROLE_LABELS.user;
}

export function userCanManageCustomer(actor: AccessActor | null | undefined, customerId: string | null | undefined): boolean {
  if (!actor || !customerId) return false;
  return can(
    { ...actor, permissions: actor.permissions ?? [], managed_customer_ids: actor.managed_customer_ids ?? [] },
    'manage-access',
    { kind: 'customer', customerId },
  );
}

export function userCanViewCustomer(actor: AccessActor | null | undefined, customerId: string | null | undefined): boolean {
  if (!actor || !customerId) return false;

  return can(
    { ...actor, permissions: actor.permissions ?? [], managed_customer_ids: actor.managed_customer_ids ?? [] },
    'read',
    { kind: 'customer', customerId },
  );
}

export function userCanViewVehicle(actor: AccessActor | null | undefined, vehicleCustomerId: string | null | undefined): boolean {
  if (!actor || !vehicleCustomerId) return false;

  return can(
    { ...actor, permissions: actor.permissions ?? [], managed_customer_ids: actor.managed_customer_ids ?? [] },
    'read',
    { kind: 'vehicle', customerId: vehicleCustomerId },
  );
}
