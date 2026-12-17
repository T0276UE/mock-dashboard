import type { NavRoute } from './types';

export const PERMISSIONS = {
  dashboardView: 'dashboard:view',
  profileRead: 'profile:read',
  profileUpdate: 'profile:update',
  customersRead: 'customers:read',
  customerAccessRead: 'customer-access:read',
  customerAccessUpdate: 'customer-access:update',
  vehiclesRead: 'vehicles:read',
  vehiclesUpload: 'vehicles:upload',
  productsRead: 'products:read',
  usersRead: 'users:read',
  usersRoleUpdate: 'users:role:update',
  usersManagerUpdate: 'users:manager:update',
} as const;

export type PermissionCode = (typeof PERMISSIONS)[keyof typeof PERMISSIONS];

export function hasPermission(
  userPermissions: readonly string[] | null | undefined,
  requiredPermission: string,
): boolean {
  return Boolean(userPermissions?.includes(requiredPermission));
}

export function hasAccess(
  userPermissions: string[] | undefined,
  route: NavRoute,
): boolean {
  if (!route.requiredPermissions || route.requiredPermissions.length === 0) {
    return true;
  }

  if (!userPermissions || userPermissions.length === 0) {
    return false;
  }

  return route.requiredPermissions.every((permission) => hasPermission(userPermissions, permission));
}
