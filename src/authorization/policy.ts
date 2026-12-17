import type { SessionUser } from '../context/UserContext';
import { hasPermission, PERMISSIONS } from '../navigation/permissions';

export type MarketplaceAction =
  | 'read'
  | 'update'
  | 'upload'
  | 'manage-access'
  | 'update-role'
  | 'update-manager';

export type HierarchyRelationship =
  | 'self'
  | 'direct-report'
  | 'transitive-descendant'
  | 'peer'
  | 'unrelated';

export type MarketplaceResource =
  | { kind: 'profile'; ownerUserId: string }
  | { kind: 'customer'; customerId: string }
  | { kind: 'vehicle'; customerId: string }
  | { kind: 'hierarchy'; targetUserId?: string; relationship?: HierarchyRelationship };

export type AuthorizationSubject = Pick<
  SessionUser,
  'user_id' | 'permissions' | 'managed_customer_ids'
>;

function hasCustomerScope(user: AuthorizationSubject, customerId: string): boolean {
  return user.managed_customer_ids.includes(customerId);
}

function isManagedRelationship(relationship: HierarchyRelationship | undefined): boolean {
  return relationship === 'direct-report' || relationship === 'transitive-descendant';
}

/**
 * Frontend capability check used to hide or disable controls before an API call.
 * Spring Security remains authoritative and must repeat every permission/scope check.
 */
export function can(
  user: AuthorizationSubject | null | undefined,
  action: MarketplaceAction,
  resource: MarketplaceResource,
): boolean {
  if (!user) return false;

  switch (resource.kind) {
    case 'profile':
      if (resource.ownerUserId !== user.user_id) return false;
      if (action === 'read') return hasPermission(user.permissions, PERMISSIONS.profileRead);
      if (action === 'update') return hasPermission(user.permissions, PERMISSIONS.profileUpdate);
      return false;

    case 'customer':
      if (!hasCustomerScope(user, resource.customerId)) return false;
      if (action === 'read') return hasPermission(user.permissions, PERMISSIONS.customersRead);
      if (action === 'manage-access') {
        return hasPermission(user.permissions, PERMISSIONS.customerAccessUpdate);
      }
      return false;

    case 'vehicle':
      if (!hasCustomerScope(user, resource.customerId)) return false;
      if (action === 'read') return hasPermission(user.permissions, PERMISSIONS.vehiclesRead);
      if (action === 'upload') return hasPermission(user.permissions, PERMISSIONS.vehiclesUpload);
      return false;

    case 'hierarchy':
      if (action === 'read') return hasPermission(user.permissions, PERMISSIONS.usersRead);
      if (!resource.targetUserId || resource.targetUserId === user.user_id) return false;
      if (!isManagedRelationship(resource.relationship)) return false;
      if (action === 'update-role') {
        return hasPermission(user.permissions, PERMISSIONS.usersRoleUpdate);
      }
      if (action === 'update-manager') {
        return hasPermission(user.permissions, PERMISSIONS.usersManagerUpdate);
      }
      return false;
  }
}
