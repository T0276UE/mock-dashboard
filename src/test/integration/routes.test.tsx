import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PERMISSIONS } from '../../navigation/permissions';
import { routes } from '../../navigation/routes';
import { makeSessionUser } from '../fixtures/users';

const state = vi.hoisted(() => ({
  currentUser: null as ReturnType<typeof makeSessionUser> | null,
  effectivePermissions: [] as string[],
  isLoading: false,
}));

vi.mock('../../context/UserContext.tsx', () => ({
  useUser: () => state,
}));
vi.mock('../../app/components/UserSelector', () => ({ default: () => <div data-testid="user-selector" /> }));
vi.mock('../../app/components/ProfileButton', () => ({ default: () => <button type="button">Profile button</button> }));
vi.mock('../../features/dashboard/pages/DashboardPage', () => ({ default: () => <h1>Dashboard page</h1> }));
vi.mock('../../features/customers/pages/CustomersPage', () => ({ default: () => <h1>Customers page</h1> }));
vi.mock('../../features/customers/pages/CustomerDetailPage', () => ({ default: ({ customerId }: { customerId: string }) => <h1>Customer detail {customerId}</h1> }));
vi.mock('../../features/products/pages/ProductsPage', () => ({ default: () => <h1>Products page</h1> }));
vi.mock('../../features/vehicles/pages/VehiclesPage', () => ({ default: () => <h1>Vehicles page</h1> }));
vi.mock('../../features/compatibility/pages/CompatibilityPage', () => ({ default: () => <h1>Compatibility page</h1> }));
vi.mock('../../features/management/pages/ManagementPage', () => ({ default: () => <h1>Management page</h1> }));
vi.mock('../../features/profile/pages/ProfilePage', () => ({ default: () => <h1>Profile page</h1> }));
vi.mock('../../features/landing/pages/LandingPage', () => ({ default: () => <h1>Landing page</h1> }));

import App from '../../App';

const routeHeadings: Record<string, string> = {
  '/': 'Dashboard page',
  '/customers': 'Customers page',
  '/products': 'Products page',
  '/vehicles': 'Vehicles page',
  '/compatibility': 'Compatibility page',
  '/management': 'Management page',
  '/profile': 'Profile page',
};

describe('route authorization integration', () => {
  beforeEach(() => {
    state.currentUser = makeSessionUser();
    state.effectivePermissions = [];
    state.isLoading = false;
  });

  it.each(routes)('renders $path when all required permissions are present', (route) => {
    state.effectivePermissions = [...(route.requiredPermissions ?? [])];
    state.currentUser = makeSessionUser({ permissions: state.effectivePermissions });
    window.history.replaceState({}, '', route.path);

    render(<App />);

    expect(screen.getByRole('heading', { name: routeHeadings[route.path] })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it.each(routes)('fails closed for $path when its grant is absent', (route) => {
    window.history.replaceState({}, '', route.path);

    render(<App />);

    expect(screen.getByRole('alert')).toHaveTextContent('Access restricted');
    expect(screen.queryByRole('heading', { name: routeHeadings[route.path] })).not.toBeInTheDocument();
  });

  it('shows only navigation destinations granted to the session', () => {
    state.effectivePermissions = [PERMISSIONS.dashboardView, PERMISSIONS.vehiclesRead];
    state.currentUser = makeSessionUser({ permissions: state.effectivePermissions });
    window.history.replaceState({}, '', '/');

    render(<App />);

    expect(screen.getByRole('link', { name: 'Dashboard' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Vehicles' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Customers' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'User Management' })).not.toBeInTheDocument();
  });

  it('navigates through the application event route without a full reload', async () => {
    const user = userEvent.setup();
    state.effectivePermissions = [PERMISSIONS.dashboardView, PERMISSIONS.vehiclesRead];
    state.currentUser = makeSessionUser({ permissions: state.effectivePermissions });
    window.history.replaceState({}, '', '/');
    render(<App />);

    await user.click(screen.getByRole('link', { name: 'Vehicles' }));

    expect(window.location.pathname).toBe('/vehicles');
    expect(screen.getByRole('heading', { name: 'Vehicles page' })).toBeInTheDocument();
  });

  it('requires both customer read permission and customer assignment for detail routes', () => {
    state.effectivePermissions = [PERMISSIONS.customersRead];
    state.currentUser = makeSessionUser({
      permissions: state.effectivePermissions,
      managed_customer_ids: ['CUST-000124'],
    });
    window.history.replaceState({}, '', '/customer/CUST-000124');
    const { unmount } = render(<App />);
    expect(screen.getByRole('heading', { name: 'Customer detail CUST-000124' })).toBeInTheDocument();

    unmount();
    window.history.replaceState({}, '', '/customer/CUST-UNASSIGNED');
    render(<App />);
    expect(screen.getByRole('alert')).toHaveTextContent('Access restricted');
  });

  it('keeps protected content hidden while session access is loading', () => {
    state.isLoading = true;
    state.effectivePermissions = [PERMISSIONS.dashboardView];
    window.history.replaceState({}, '', '/');

    render(<App />);

    expect(screen.getByText('Loading your marketplace access…')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Dashboard page' })).not.toBeInTheDocument();
  });
});
