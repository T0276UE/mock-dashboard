import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const state = vi.hoisted(() => {
  const currentUser = {
    user_id: '11111111-1111-1111-1111-111111111111',
    name: 'Internal Developer',
    email: 'internal.developer@example.com',
    manager_user_id: null,
    role: 'admin' as const,
    permissions: [
      'dashboard:view',
      'profile:read',
      'profile:update',
      'customers:read',
      'customer-access:read',
      'customer-access:update',
      'vehicles:read',
      'vehicles:upload',
      'products:read',
      'users:read',
      'users:role:update',
      'users:manager:update',
    ],
    status: 'active' as const,
    managed_customer_ids: ['CUST-000124'],
  };
  return {
    currentUser,
    users: [currentUser],
    session: { provider: 'external' as const, isAuthenticated: true, issuedAt: '2026-01-01T00:00:00.000Z' },
  };
});

vi.mock('../../context/UserContext.tsx', () => ({
  useUser: () => ({
    ...state,
    isLoading: false,
    isSyncingAccess: false,
    databricksSource: 'seed',
    syncError: null,
    effectiveRoles: [state.currentUser.role],
    effectivePermissions: state.currentUser.permissions,
    setCurrentUser: vi.fn(),
    setUserAccessProfile: vi.fn().mockResolvedValue(undefined),
    getCustomerAccessForUser: vi.fn(),
    getUserAccessForCustomer: vi.fn(),
    grantCustomerAccessToUser: vi.fn(),
    revokeCustomerAccessFromUser: vi.fn(),
    refreshAccessData: vi.fn(),
    handleLoginSuccess: vi.fn(),
    logout: vi.fn(),
  }),
}));

import App from '../../App';

describe('internal-release smoke coverage', () => {
  beforeEach(() => {
    window.history.replaceState({}, '', '/');
  });

  it('boots the application shell and renders the dashboard without live data', () => {
    render(<App />);

    expect(screen.getByText('CV Data Marketplace')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(screen.getByText('Awaiting API connection')).toBeInTheDocument();
    expect(screen.getByRole('complementary', { name: 'Navigation' })).toBeInTheDocument();
  });

  it('moves from the dashboard to an authorized customer list', async () => {
    const user = userEvent.setup();
    render(<App />);

    await user.click(screen.getByRole('link', { name: 'Customers' }));

    expect(window.location.pathname).toBe('/customers');
    expect(screen.getByRole('heading', { name: /Manage accounts, hierarchy/ })).toBeInTheDocument();
    expect(screen.getByText('Motorq')).toBeInTheDocument();
  });
});
