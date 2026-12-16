import type { NavRoute } from './types';
import { PERMISSIONS } from './permissions';

export const routes: NavRoute[] = [
  {
    id: 'dashboard',
    path: '/',
    name: 'Dashboard',
    component: 'DashboardPage',
    exact: true,
    requiredPermissions: [PERMISSIONS.dashboardView],
  },
  {
    id: 'customers',
    path: '/customers',
    name: 'Customers',
    component: 'CustomersPage',
    requiredPermissions: [PERMISSIONS.customersRead],
  },
  {
    id: 'products',
    path: '/products',
    name: 'Products',
    component: 'ProductsPage',
    requiredPermissions: [PERMISSIONS.productsRead],
  },
  {
    id: 'vehicles',
    path: '/vehicles',
    name: 'Vehicles',
    component: 'VehiclesPage',
    requiredPermissions: [PERMISSIONS.vehiclesRead],
  },
  {
    id: 'compat',
    path: '/compatibility',
    name: 'Compatibility',
    component: 'CompatibilityPage',
    requiredPermissions: [PERMISSIONS.productsRead],
  },
  {
    id: 'manage',
    path: '/management',
    name: 'User Management',
    component: 'ManagementPage',
    requiredPermissions: [PERMISSIONS.usersRead],
  },
  {
    id: 'profile',
    path: '/profile',
    name: 'Profile',
    component: 'ProfilePage',
    requiredPermissions: [PERMISSIONS.profileRead],
    hideFromNavigation: true,
  },
];
