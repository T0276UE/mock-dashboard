import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useMarketplaceAuthorization } from '../../authorization/useMarketplaceAuthorization';
import { PERMISSIONS } from '../../navigation/permissions';
import { makeSessionUser } from '../fixtures/users';

const state = vi.hoisted(() => ({
  currentUser: null as ReturnType<typeof makeSessionUser> | null,
}));

vi.mock('../../context/UserContext', () => ({
  useUser: () => ({ currentUser: state.currentUser }),
}));

function AuthorizationProbe() {
  const can = useMarketplaceAuthorization();
  return (
    <output>
      {can('read', { kind: 'vehicle', customerId: 'CUST-1' }) ? 'allowed' : 'denied'}
    </output>
  );
}

describe('useMarketplaceAuthorization', () => {
  beforeEach(() => {
    state.currentUser = null;
  });

  it('fails closed while the session user is unavailable', () => {
    render(<AuthorizationProbe />);
    expect(screen.getByText('denied')).toBeInTheDocument();
  });

  it('combines the permission grant with customer scope', () => {
    state.currentUser = makeSessionUser({
      permissions: [PERMISSIONS.vehiclesRead],
      managed_customer_ids: ['CUST-1'],
    });
    render(<AuthorizationProbe />);
    expect(screen.getByText('allowed')).toBeInTheDocument();
  });
});
