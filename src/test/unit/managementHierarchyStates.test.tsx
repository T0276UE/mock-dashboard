import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import UserPermissionManager from '../../features/management/components/UserPermissionManager';
import { PERMISSIONS } from '../../navigation/permissions';
import { makeSessionUser } from '../fixtures/users';

const mocks = vi.hoisted(() => ({
  context: {} as Record<string, unknown>,
  fetchManagementTree: vi.fn(),
  replaceUserManager: vi.fn(),
}));

vi.mock('../../context/UserContext.tsx', () => ({
  useUser: () => mocks.context,
}));

vi.mock('../../services/backendApi', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/backendApi')>();
  return {
    ...actual,
    isBackendSessionEnabled: () => true,
    fetchManagementTree: (...args: unknown[]) => mocks.fetchManagementTree(...args),
    replaceUserManager: (...args: unknown[]) => mocks.replaceUserManager(...args),
  };
});

const alice = makeSessionUser({
  user_id: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
  name: 'Alice Admin',
  email: 'alice@example.com',
  role: 'admin',
  permissions: [PERMISSIONS.usersRead, PERMISSIONS.usersManagerUpdate],
});
const bob = makeSessionUser({
  user_id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
  name: 'Bob Report',
  email: 'bob@example.com',
  manager_user_id: alice.user_id,
});

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
}

describe('management hierarchy loading states', () => {
  beforeEach(() => {
    mocks.context = {
      users: [alice, bob],
      currentUser: alice,
      session: { isAuthenticated: true },
      isLoading: false,
      setUserAccessProfile: vi.fn().mockResolvedValue(undefined),
      grantCustomerAccessToUser: vi.fn(),
      revokeCustomerAccessFromUser: vi.fn(),
      isSyncingAccess: false,
      syncError: null,
    };
  });

  it('shows a stable loading state while a hierarchy snapshot is pending', async () => {
    const user = userEvent.setup();
    const request = deferred<never>();
    mocks.fetchManagementTree.mockReturnValue(request.promise);

    render(<UserPermissionManager />);
    await waitFor(() => expect(mocks.fetchManagementTree).toHaveBeenCalled());
    await user.click(screen.getByRole('button', { name: 'Management tree' }));

    expect(screen.getByText('Loading snapshot…')).toBeInTheDocument();
    expect(screen.getAllByText('Alice Admin').length).toBeGreaterThan(0);
  });

  it('falls back to the local hierarchy and explains a backend failure', async () => {
    mocks.fetchManagementTree.mockRejectedValue(new Error('service unavailable'));

    render(<UserPermissionManager />);

    expect(await screen.findByText(/Live hierarchy unavailable/)).toBeInTheDocument();
    expect(screen.getByText(/service unavailable/)).toBeInTheDocument();
    expect(screen.getByText('Alice Admin')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText('Loading snapshot…')).not.toBeInTheDocument());
  });

  it('does not request hierarchy data before authentication is ready', () => {
    mocks.context = { ...mocks.context, session: null };

    render(<UserPermissionManager />);

    expect(mocks.fetchManagementTree).not.toHaveBeenCalled();
    expect(screen.getByText('Alice Admin')).toBeInTheDocument();
  });
});
