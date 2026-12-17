import type { SessionUser } from '../../context/UserContext';

export function makeSessionUser(overrides: Partial<SessionUser> = {}): SessionUser {
  return {
    user_id: '11111111-1111-1111-1111-111111111111',
    name: 'Test User',
    email: 'test.user@example.com',
    manager_user_id: null,
    role: 'user',
    permissions: [],
    status: 'active',
    managed_customer_ids: [],
    ...overrides,
  };
}
