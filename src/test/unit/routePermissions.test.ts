import { describe, expect, it } from 'vitest';
import { hasAccess, hasPermission, PERMISSIONS } from '../../navigation/permissions';
import { routes } from '../../navigation/routes';

describe('route permission definitions', () => {
  it.each(routes)('$path requires its declared grants', (route) => {
    expect(hasAccess(route.requiredPermissions, route)).toBe(true);
    expect(hasAccess([], route)).toBe(route.requiredPermissions?.length === 0);
  });

  it('uses exact permission codes without prefix or role inference', () => {
    expect(hasPermission(['vehicles:upload'], PERMISSIONS.vehiclesRead)).toBe(false);
    expect(hasPermission(['admin'], PERMISSIONS.usersRead)).toBe(false);
    expect(hasPermission([PERMISSIONS.usersRead], PERMISSIONS.usersRead)).toBe(true);
  });

  it('allows explicitly public routes and denies protected routes without a session grant', () => {
    const publicRoute = {
      id: 'public-test',
      path: '/public-test',
      name: 'Public test',
      component: 'PublicTestPage',
    };

    expect(hasAccess(undefined, publicRoute)).toBe(true);
    expect(hasAccess(undefined, routes[0])).toBe(false);
  });

  it('has a unique path and identifier for every route', () => {
    expect(new Set(routes.map((route) => route.path)).size).toBe(routes.length);
    expect(new Set(routes.map((route) => route.id)).size).toBe(routes.length);
  });
});
