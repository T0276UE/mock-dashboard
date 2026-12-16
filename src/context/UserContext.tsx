import { createContext, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import type { Role } from '../navigation/types';
import { seedUsers, toSessionUser } from './utils/userSeed';
import { loadSessionContext, saveSessionContext } from './utils/sessionStorage';
import {
  addCustomerToUserAccess,
  databricksAccessClient,
  getCustomerIdsForUser,
  getUserIdsForCustomer,
  removeCustomerFromUserAccess,
  type AccessDataSource,
  type UserAccessProfileUpdate,
} from '../services/databricksAccessService';
import {
  createDevSession,
  fetchDevUsers,
  fetchMeContext,
  fetchSessionMe,
  fetchUsers,
  isBackendSessionEnabled,
  replaceUserRole,
} from '../services/backendApi';

export interface User {
  user_id: string;
  name: string;
  email: string;
  manager_user_id?: string | null;
}

export interface SessionUser extends User {
  role: Role;
  permissions: string[];
  status: 'active' | 'pending' | 'inactive';
  managed_customer_ids: string[];
}

export interface SessionState {
  provider: 'external' | 'demo';
  isAuthenticated: boolean;
  accessToken?: string;
  issuedAt: string;
  expiresAt?: string;
}

export interface LoginResult {
  session: SessionState;
  user: SessionUser;
  users?: SessionUser[];
}

// This adapter contract is meant for wiring real auth providers later.
export interface ExternalAuthAdapter {
  restoreSession: () => Promise<LoginResult | null>;
  signIn: () => Promise<LoginResult>;
  signOut: () => Promise<void>;
}

interface UserContextType {
  currentUser: SessionUser | null;
  users: SessionUser[];
  session: SessionState | null;
  isLoading: boolean;
  isSyncingAccess: boolean;
  databricksSource: AccessDataSource;
  syncError: string | null;
  effectiveRoles: Role[];
  effectivePermissions: string[];
  setCurrentUser: (user: User | null) => void;
  setUserAccessProfile: (userId: string, updates: UserAccessProfileUpdate) => Promise<void>;
  getCustomerAccessForUser: (userId: string) => Promise<string[]>;
  getUserAccessForCustomer: (customerId: string) => Promise<string[]>;
  grantCustomerAccessToUser: (userId: string, customerId: string) => Promise<string[]>;
  revokeCustomerAccessFromUser: (userId: string, customerId: string) => Promise<string[]>;
  refreshAccessData: () => Promise<void>;
  handleLoginSuccess: (payload: LoginResult) => void;
  logout: () => void;
}

const UserContext = createContext<UserContextType | undefined>(undefined);

export function UserProvider({ children }: { children: ReactNode }) {
  const [users, setUsers] = useState<SessionUser[]>(seedUsers);
  const [currentUser, setCurrentUserState] = useState<SessionUser | null>(null);
  const [session, setSession] = useState<SessionState | null>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [isSyncingAccess, setIsSyncingAccess] = useState(false);
  const [databricksSource, setDatabricksSource] = useState<AccessDataSource>('seed');
  const [syncError, setSyncError] = useState<string | null>(null);
  const sessionSwitchRequestId = useRef(0);
  const sessionSwitchQueue = useRef<Promise<void>>(Promise.resolve());

  const resolveSessionUser = (user: User | SessionUser | null, sourceUsers: SessionUser[]): SessionUser | null => {
    if (!user) return null;

    const matched = sourceUsers.find((candidate) => candidate.user_id === user.user_id);
    if (matched) return matched;

    return toSessionUser(user);
  };

  const normalizeSessionStatus = (status: string | null | undefined): SessionUser['status'] => {
    const normalized = String(status ?? '').toLowerCase();
    if (normalized === 'pending') return 'pending';
    if (normalized === 'inactive' || normalized === 'suspended') return 'inactive';
    return 'active';
  };

  const normalizeSessionRole = (role: string | null | undefined): Role => {
    if (role === 'admin') return 'admin';
    return 'user';
  };

  const refreshAccessData = async () => {
    setIsSyncingAccess(true);
    setSyncError(null);

    try {
      const snapshot = await databricksAccessClient.fetchAccessSnapshot();
      if (!snapshot.users.length) return;

      setDatabricksSource(snapshot.source);
      setUsers(snapshot.users);

      setCurrentUserState((prev) => {
        if (!prev) return prev;
        return snapshot.users.find((candidate) => candidate.user_id === prev.user_id) ?? prev;
      });
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Failed to sync Databricks access data.';
      setSyncError(message);
      console.error('Failed to refresh Databricks access data:', error);
    } finally {
      setIsSyncingAccess(false);
    }
  };

  useEffect(() => {
    let isMounted = true;

    const bootstrap = async () => {
      let preferredUserId: string | null = null;

      const tryBootstrapFromBackend = async () => {
        if (!isBackendSessionEnabled()) return false;

        try {
          const devUsers = await fetchDevUsers();
          if (!devUsers.length) return false;

          const mappedUsers: SessionUser[] = devUsers.map((user) => ({
            user_id: user.userId,
            name: user.displayName,
            email: user.email ?? `${user.userId}@example.com`,
            manager_user_id: user.managerUserId,
            role: normalizeSessionRole(user.role),
            permissions: Array.isArray(user.permissions) ? user.permissions : [],
            status: normalizeSessionStatus(user.status),
            managed_customer_ids: Array.isArray(user.managedCustomerIds) ? user.managedCustomerIds : [],
          }));

          setUsers(mappedUsers);

          const preferredUser = mappedUsers.find((candidate) => candidate.user_id === preferredUserId);
          const sessionUser = preferredUser ?? mappedUsers[0];
          if (!sessionUser) return false;

          await createDevSession({ userId: sessionUser.user_id });
          const meContext = await fetchMeContext();
          const meContextUserId = meContext.userId;

          if (!meContextUserId) return false;

          const matchedCurrent = mappedUsers.find((candidate) => candidate.user_id === meContextUserId) ?? mappedUsers[0];
          const current: SessionUser = {
            ...matchedCurrent,
            role: normalizeSessionRole(meContext.role),
            permissions: meContext.effectivePermissions,
            managed_customer_ids: meContext.managedCustomerIds,
          };

          setCurrentUserState(current);
          setSession({
            provider: 'external',
            isAuthenticated: true,
            issuedAt: new Date().toISOString(),
          });

          return true;
        } catch (error) {
          console.error('Failed to bootstrap backend dev session flow:', error);
        }

        try {
          const [sessionMe, backendUsers] = await Promise.all([fetchSessionMe(), fetchUsers()]);

          const mappedUsers: SessionUser[] = backendUsers.map((user) => ({
            user_id: user.userId,
            name: user.name,
            email: user.email,
            manager_user_id: user.managerUserId,
            role: user.role,
            permissions: user.permissions,
            status: user.status,
            managed_customer_ids: [],
          }));

          const withManagedCustomers = await Promise.all(
            mappedUsers.map(async (user) => ({
              ...user,
              managed_customer_ids: await getCustomerIdsForUser(user.user_id),
            })),
          );

          if (!withManagedCustomers.length) return false;

          setUsers(withManagedCustomers);

          const matchedCurrentUser =
            withManagedCustomers.find((candidate) => candidate.user_id === sessionMe.userId) ??
            withManagedCustomers[0];

          setCurrentUserState({
            ...matchedCurrentUser,
            permissions: sessionMe.effectivePermissions,
            managed_customer_ids: sessionMe.managedCustomerIds,
          });

          setSession({
            provider: 'external',
            isAuthenticated: true,
            issuedAt: new Date().toISOString(),
          });

          return true;
        } catch (error) {
          console.error('Failed to bootstrap session from backend:', error);
          return false;
        }
      };

      try {
        const parsed = loadSessionContext();
        if (parsed) {
          if (Array.isArray(parsed.users) && parsed.users.length) {
            setUsers(parsed.users);
          }

          if (parsed.currentUser) {
            preferredUserId = parsed.currentUser.user_id;
            setCurrentUserState(parsed.currentUser);
          }

          if (parsed.session) {
            setSession(parsed.session);
          }
        }
      } catch (error) {
        console.error('Failed to restore session context:', error);
      }

      if (!isMounted) return;

      const restoredFromBackend = await tryBootstrapFromBackend();

      if (!isMounted) return;

      if (restoredFromBackend) {
        setDatabricksSource('databricks-http');
        setIsLoading(false);
        return;
      }

      if (isBackendSessionEnabled()) {
        // Backend mode is authoritative. Do not silently restore role-derived or
        // local demo grants when authentication or permission resolution fails.
        setUsers([]);
        setCurrentUserState(null);
        setSession(null);
        setIsLoading(false);
        return;
      }

      await refreshAccessData();

      if (!isMounted) return;
      setIsLoading(false);
    };

    void bootstrap();

    return () => {
      isMounted = false;
    };
  }, []);

  useEffect(() => {
    if (isLoading) return;

    saveSessionContext({ users, currentUser, session });
  }, [users, currentUser, session, isLoading]);

  const effectiveRoles = useMemo<Role[]>(() => {
    if (!currentUser) return ['user'];
    return [currentUser.role];
  }, [currentUser]);

  const effectivePermissions = useMemo<string[]>(() => {
    return currentUser ? [...new Set(currentUser.permissions)] : [];
  }, [currentUser]);

  const setCurrentUser = (user: User | null) => {
    const next = resolveSessionUser(user, users);
    const previousUser = currentUser;
    setCurrentUserState(next);

    if (next) {
      if (isBackendSessionEnabled()) {
        const requestId = ++sessionSwitchRequestId.current;
        const switchRequest = sessionSwitchQueue.current.then(() =>
          createDevSession({ userId: next.user_id }),
        );
        sessionSwitchQueue.current = switchRequest.then(
          () => undefined,
          () => undefined,
        );

        void (async () => {
          try {
            const switchedSession = await switchRequest;
            if (requestId !== sessionSwitchRequestId.current) return;

            setCurrentUserState({
              ...next,
              user_id: switchedSession.userId,
              name: switchedSession.displayName,
              role: normalizeSessionRole(switchedSession.role),
              permissions: switchedSession.effectivePermissions,
              managed_customer_ids: switchedSession.managedCustomerIds,
            });
            setSession({
              provider: 'external',
              isAuthenticated: true,
              issuedAt: switchedSession.issuedAt,
            });
          } catch (error) {
            if (requestId !== sessionSwitchRequestId.current) return;

            setCurrentUserState((activeUser) =>
              activeUser?.user_id === next.user_id ? previousUser : activeUser,
            );
            const message = error instanceof Error ? error.message : 'Failed to switch backend session user.';
            setSyncError(message);
            console.error('Failed to switch backend session user:', error);
          }
        })();
        return;
      }

      setSession((prev) => ({
        provider: prev?.provider ?? 'demo',
        isAuthenticated: true,
        accessToken: prev?.accessToken,
        issuedAt: prev?.issuedAt ?? new Date().toISOString(),
        expiresAt: prev?.expiresAt,
      }));
      return;
    }

    sessionSwitchRequestId.current += 1;
    setSession(null);
  };

  const setUserAccessProfile = async (
    userId: string,
    updates: UserAccessProfileUpdate,
  ) => {
    setSyncError(null);

    try {
      if (isBackendSessionEnabled()) {
        if (updates.role) {
          await replaceUserRole(userId, { role: updates.role });
        }
      } else {
        await databricksAccessClient.updateUserAccessProfile(userId, updates);
      }
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Failed to persist access profile changes.';
      setSyncError(message);
      console.error('Failed to persist access profile update:', error);
      throw error;
    }

    setUsers((prevUsers) =>
      prevUsers.map((user) => {
        if (user.user_id !== userId) return user;

        const nextRole = updates.role ?? user.role;

        return {
          ...user,
          ...updates,
          role: nextRole,
          managed_customer_ids: updates.managed_customer_ids ?? user.managed_customer_ids,
        };
      }),
    );

    setCurrentUserState((prev) => {
      if (!prev || prev.user_id !== userId) return prev;

      const nextRole = updates.role ?? prev.role;
      return {
        ...prev,
        ...updates,
        role: nextRole,
        managed_customer_ids: updates.managed_customer_ids ?? prev.managed_customer_ids,
      };
    });

  };

  const syncManagedCustomersToState = (userId: string, managedCustomerIds: string[]) => {
    setUsers((prevUsers) =>
      prevUsers.map((user) => {
        if (user.user_id !== userId) return user;
        return {
          ...user,
          managed_customer_ids: managedCustomerIds,
        };
      }),
    );

    setCurrentUserState((prev) => {
      if (!prev || prev.user_id !== userId) return prev;
      return {
        ...prev,
        managed_customer_ids: managedCustomerIds,
      };
    });
  };

  const getCustomerAccessForUser = async (userId: string): Promise<string[]> => {
    try {
      setSyncError(null);
      return await getCustomerIdsForUser(userId);
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Failed to load customer access for user.';
      setSyncError(message);
      throw error;
    }
  };

  const getUserAccessForCustomer = async (customerId: string): Promise<string[]> => {
    try {
      setSyncError(null);
      return await getUserIdsForCustomer(customerId);
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Failed to load user access for customer.';
      setSyncError(message);
      throw error;
    }
  };

  const grantCustomerAccessToUser = async (userId: string, customerId: string): Promise<string[]> => {
    try {
      setSyncError(null);
      const updatedCustomerIds = await addCustomerToUserAccess(userId, customerId);
      syncManagedCustomersToState(userId, updatedCustomerIds);
      return updatedCustomerIds;
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Failed to grant customer access.';
      setSyncError(message);
      throw error;
    }
  };

  const revokeCustomerAccessFromUser = async (userId: string, customerId: string): Promise<string[]> => {
    try {
      setSyncError(null);
      const updatedCustomerIds = await removeCustomerFromUserAccess(userId, customerId);
      syncManagedCustomersToState(userId, updatedCustomerIds);
      return updatedCustomerIds;
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Failed to revoke customer access.';
      setSyncError(message);
      throw error;
    }
  };

  const handleLoginSuccess = (payload: LoginResult) => {
    if (payload.users && payload.users.length) {
      setUsers(payload.users);
    }

    setCurrentUserState(payload.user);
    setSession(payload.session);
  };

  const logout = () => {
    setCurrentUserState(null);
    setSession(null);
  };

  return (
    <UserContext.Provider
      value={{
        currentUser,
        users,
        session,
        isLoading,
        isSyncingAccess,
        databricksSource,
        syncError,
        effectiveRoles,
        effectivePermissions,
        setCurrentUser,
        setUserAccessProfile,
        getCustomerAccessForUser,
        getUserAccessForCustomer,
        grantCustomerAccessToUser,
        revokeCustomerAccessFromUser,
        refreshAccessData,
        handleLoginSuccess,
        logout,
      }}
    >
      {children}
    </UserContext.Provider>
  );
}

export function useUser() {
  const context = useContext(UserContext);
  if (context === undefined) {
    throw new Error('useUser must be used within UserProvider');
  }
  return context;
}
