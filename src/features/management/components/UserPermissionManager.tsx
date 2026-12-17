import { useEffect, useMemo, useState, type CSSProperties, type ReactNode } from 'react';
import { useUser, type SessionUser } from '../../../context/UserContext.tsx';
import { customers } from '../../../data/customers';
import {
  fetchManagementTree,
  isBackendSessionEnabled,
  replaceUserManager,
  type ManagementTreeNodeResponse,
} from '../../../services/backendApi';
import { hasPermission, PERMISSIONS } from '../../../navigation/permissions';
import RoleSelector from './RoleSelector';
import type { Role } from '../../../navigation/types';
import './UserPermissionManager.css';

type ManagementTab = 'permissions' | 'customers' | 'tree';

interface HierarchyNode {
  user: SessionUser;
  depth: number;
  directReportCount: number;
  hasMoreChildren: boolean;
  children: HierarchyNode[];
}

const PERMISSION_COLUMNS = [
  { key: PERMISSIONS.dashboardView, label: 'Dashboard' },
  { key: PERMISSIONS.profileRead, label: 'Profile read' },
  { key: PERMISSIONS.profileUpdate, label: 'Profile update' },
  { key: PERMISSIONS.customersRead, label: 'Customers' },
  { key: PERMISSIONS.customerAccessRead, label: 'Access read' },
  { key: PERMISSIONS.customerAccessUpdate, label: 'Access update' },
  { key: PERMISSIONS.vehiclesRead, label: 'Vehicles' },
  { key: PERMISSIONS.vehiclesUpload, label: 'Upload' },
  { key: PERMISSIONS.productsRead, label: 'Products' },
  { key: PERMISSIONS.usersRead, label: 'Users' },
  { key: PERMISSIONS.usersRoleUpdate, label: 'Role update' },
  { key: PERMISSIONS.usersManagerUpdate, label: 'Manager update' },
] as const;

function getInitials(name: string) {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((part) => part[0]?.toUpperCase()).join('');
}

function PersonCell({ user }: { user: SessionUser }) {
  return (
    <div className="um-person">
      <span className="um-avatar" aria-hidden>{getInitials(user.name)}</span>
      <span className="um-person-copy"><strong>{user.name}</strong><small>{user.email}</small></span>
    </div>
  );
}

function buildHierarchy(users: SessionUser[], rootUser: SessionUser | undefined): HierarchyNode | null {
  if (!rootUser) return null;
  const childrenByManager = new Map<string, SessionUser[]>();
  users.forEach((user) => {
    if (!user.manager_user_id) return;
    const children = childrenByManager.get(user.manager_user_id) ?? [];
    children.push(user);
    childrenByManager.set(user.manager_user_id, children);
  });
  childrenByManager.forEach((children) => children.sort((a, b) => a.name.localeCompare(b.name)));

  const visit = (user: SessionUser, depth: number, path: Set<string>): HierarchyNode => {
    if (path.has(user.user_id)) return { user, depth, directReportCount: 0, hasMoreChildren: false, children: [] };
    const nextPath = new Set(path).add(user.user_id);
    const directReports = childrenByManager.get(user.user_id) ?? [];
    return {
      user,
      depth,
      directReportCount: directReports.length,
      hasMoreChildren: false,
      children: directReports.map((child) => visit(child, depth + 1, nextPath)),
    };
  };
  return visit(rootUser, 0, new Set());
}

function mapBackendHierarchy(node: ManagementTreeNodeResponse, users: SessionUser[]): HierarchyNode {
  const localUser = users.find((user) => user.user_id === node.userId);
  const role: SessionUser['role'] = node.role === 'admin' ? 'admin' : 'user';
  const status: SessionUser['status'] = node.status === 'pending' || node.status === 'inactive' ? node.status : 'active';
  return {
    user: {
      ...(localUser ?? {
        permissions: [],
        managed_customer_ids: [],
      }),
      user_id: node.userId,
      name: node.displayName,
      email: node.email,
      manager_user_id: node.managerUserId,
      role,
      status,
    },
    depth: node.depth,
    directReportCount: node.directReportCount,
    hasMoreChildren: node.hasMoreChildren,
    children: node.children.map((child) => mapBackendHierarchy(child, users)),
  };
}

function flattenHierarchy(root: HierarchyNode | null): HierarchyNode[] {
  return root ? [root, ...root.children.flatMap(flattenHierarchy)] : [];
}

export function UserPermissionManager() {
  const {
    users, currentUser, session, isLoading, setUserAccessProfile, grantCustomerAccessToUser,
    revokeCustomerAccessFromUser, isSyncingAccess, syncError,
  } = useUser();
  const isAdministrator = currentUser?.role === 'admin';
  const canReadCustomerAccess = hasPermission(currentUser?.permissions, PERMISSIONS.customerAccessRead);
  const canUpdateCustomerAccess = canReadCustomerAccess
    && hasPermission(currentUser?.permissions, PERMISSIONS.customerAccessUpdate);
  const canUpdateRoles = hasPermission(currentUser?.permissions, PERMISSIONS.usersRoleUpdate);
  const canUpdateManagers = hasPermission(currentUser?.permissions, PERMISSIONS.usersManagerUpdate);
  const canUpdateUserDetails = canUpdateRoles || canUpdateManagers;
  const [activeTab, setActiveTab] = useState<ManagementTab>(
    isAdministrator || !canReadCustomerAccess ? 'permissions' : 'customers',
  );
  const [search, setSearch] = useState('');
  const [savedAt, setSavedAt] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [draftCustomers, setDraftCustomers] = useState<Record<string, string[]>>({});
  const [dirtyUsers, setDirtyUsers] = useState<Set<string>>(new Set());
  const [maximumDepth, setMaximumDepth] = useState(isAdministrator ? 3 : 2);
  const [maximumNodes, setMaximumNodes] = useState(3);
  const [limitsOpen, setLimitsOpen] = useState(false);
  const [selectedTreeUserId, setSelectedTreeUserId] = useState<string | null>(null);
  const [editingReportingLines, setEditingReportingLines] = useState(false);
  const [draftRole, setDraftRole] = useState<Role>('user');
  const [draftManagerId, setDraftManagerId] = useState('');
  const [confirmingManager, setConfirmingManager] = useState(false);
  const [managerSaving, setManagerSaving] = useState(false);
  const [backendHierarchy, setBackendHierarchy] = useState<HierarchyNode | null>(null);
  const [hierarchyLoading, setHierarchyLoading] = useState(false);
  const [hierarchyError, setHierarchyError] = useState<string | null>(null);
  const [treeVersion, setTreeVersion] = useState<number | null>(null);
  const [availableDepth, setAvailableDepth] = useState<number | null>(null);

  useEffect(() => {
    // This reset intentionally synchronizes tab/display state to a switched login context.
    // oxlint-disable-next-line react/set-state-in-effect
    setActiveTab(isAdministrator || !canReadCustomerAccess ? 'permissions' : 'customers');
    setSearch('');
    setMaximumDepth(isAdministrator ? 3 : 2);
    setSelectedTreeUserId(null);
    setEditingReportingLines(false);
  }, [canReadCustomerAccess, currentUser?.user_id, isAdministrator]);

  useEffect(() => {
    // Drafts must be replaced when the shared user snapshot is refreshed from the backend.
    // oxlint-disable-next-line react/set-state-in-effect
    setDraftCustomers(Object.fromEntries(users.map((user) => [user.user_id, [...user.managed_customer_ids]])));
    setDirtyUsers(new Set());
  }, [users]);

  const fallbackHierarchyRoot = useMemo(() => {
    if (!currentUser) return null;
    const parent = currentUser.manager_user_id ? users.find((user) => user.user_id === currentUser.manager_user_id) : currentUser;
    return buildHierarchy(users, isAdministrator ? parent : currentUser);
  }, [currentUser, isAdministrator, users]);
  const hierarchyRoot = backendHierarchy ?? fallbackHierarchyRoot;
  const hierarchyUsers = useMemo(() => flattenHierarchy(hierarchyRoot), [hierarchyRoot]);
  const selectedTreeNode = hierarchyUsers.find((node) => node.user.user_id === selectedTreeUserId)
    ?? hierarchyUsers.find((node) => node.user.user_id === currentUser?.user_id) ?? hierarchyUsers[0];
  const selectedTreeUser = selectedTreeNode?.user;
  const selectedManager = users.find((user) => user.user_id === selectedTreeUser?.manager_user_id);
  const selectedReports = selectedTreeNode?.children.map((child) => child.user) ?? [];
  const currentActorTreeNode = hierarchyUsers.find((node) => node.user.user_id === currentUser?.user_id) ?? null;
  const actorSubtree = flattenHierarchy(currentActorTreeNode);
  const editableTargetIds = new Set(actorSubtree.slice(1).map((node) => node.user.user_id));
  const selectedTargetIsEditable = Boolean(
    selectedTreeUser && editableTargetIds.has(selectedTreeUser.user_id),
  );

  const scopedUsers = useMemo(() => {
    if (!currentUser) return [];
    if (isAdministrator) return hierarchyUsers.map((node) => node.user);
    const directReports = users.filter((user) => user.manager_user_id === currentUser.user_id);
    return activeTab === 'permissions' ? [currentUser, ...directReports] : directReports;
  }, [activeTab, currentUser, hierarchyUsers, isAdministrator, users]);
  const filteredUsers = useMemo(() => {
    const term = search.trim().toLowerCase();
    return term ? scopedUsers.filter((user) => `${user.name} ${user.email}`.toLowerCase().includes(term)) : scopedUsers;
  }, [scopedUsers, search]);
  const visibleCustomers = useMemo(() => {
    const available = new Set(currentUser?.managed_customer_ids ?? []);
    return customers.filter((customer) => available.has(customer.customerId)).slice(0, isAdministrator ? 6 : 4);
  }, [currentUser?.managed_customer_ids, isAdministrator]);

  const markDirty = (userId: string) => setDirtyUsers((current) => new Set(current).add(userId));
  const toggleCustomer = (userId: string, customerId: string) => {
    if (!canUpdateCustomerAccess) return;
    setDraftCustomers((current) => {
      const next = new Set(current[userId] ?? []);
      if (next.has(customerId)) next.delete(customerId); else next.add(customerId);
      return { ...current, [userId]: [...next] };
    });
    markDirty(userId);
  };
  const discardChanges = () => {
    setDraftCustomers(Object.fromEntries(users.map((user) => [user.user_id, [...user.managed_customer_ids]])));
    setDirtyUsers(new Set());
    setActionError(null);
  };
  const saveChanges = async () => {
    setSaving(true);
    setActionError(null);
    try {
      for (const userId of dirtyUsers) {
        const user = users.find((candidate) => candidate.user_id === userId);
        if (!user) continue;
        const nextCustomers = draftCustomers[userId] ?? [];
        const previous = new Set(user.managed_customer_ids);
        for (const customerId of nextCustomers.filter((id) => !previous.has(id))) await grantCustomerAccessToUser(userId, customerId);
        for (const customerId of user.managed_customer_ids.filter((id) => !nextCustomers.includes(id))) await revokeCustomerAccessFromUser(userId, customerId);
      }
      setDirtyUsers(new Set());
      setSavedAt(new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }));
    } catch (error) {
      setActionError(error instanceof Error ? error.message : 'Unable to save user-management changes.');
    } finally {
      setSaving(false);
    }
  };
  const beginReportingEdit = () => {
    if (!selectedTreeUser || !canUpdateUserDetails || !selectedTargetIsEditable) return;
    setDraftRole(selectedTreeUser.role);
    setDraftManagerId(selectedTreeUser.manager_user_id ?? '');
    setEditingReportingLines(true);
  };
  const loadBackendHierarchy = async () => {
    if (!currentUser || isLoading || !session?.isAuthenticated || !isBackendSessionEnabled()) return;
    setHierarchyLoading(true);
    setHierarchyError(null);
    try {
      const response = await fetchManagementTree(maximumDepth);
      setBackendHierarchy(mapBackendHierarchy(response.root, users));
      setTreeVersion(response.treeVersion);
      setAvailableDepth(response.availableDepth);
    } catch (error) {
      setBackendHierarchy(null);
      setHierarchyError(error instanceof Error ? error.message : 'Unable to load the management hierarchy.');
    } finally {
      setHierarchyLoading(false);
    }
  };

  useEffect(() => {
    let active = true;
    if (!currentUser || isLoading || !session?.isAuthenticated || !isBackendSessionEnabled()) {
      // Clearing a remote snapshot is intentional when switching to demo/local mode.
      // oxlint-disable-next-line react/set-state-in-effect
      setBackendHierarchy(null);
      setTreeVersion(null);
      setAvailableDepth(null);
      return () => { active = false; };
    }
    setHierarchyLoading(true);
    setHierarchyError(null);
    void fetchManagementTree(maximumDepth).then((response) => {
      if (!active) return;
      setBackendHierarchy(mapBackendHierarchy(response.root, users));
      setTreeVersion(response.treeVersion);
      setAvailableDepth(response.availableDepth);
    }).catch((error: unknown) => {
      if (!active) return;
      setBackendHierarchy(null);
      setHierarchyError(error instanceof Error ? error.message : 'Unable to load the management hierarchy.');
    }).finally(() => {
      if (active) setHierarchyLoading(false);
    });
    return () => { active = false; };
  }, [currentUser, isLoading, maximumDepth, session?.isAuthenticated, users]);

  const applyManagerChange = async () => {
    if (!selectedTreeUser || !canUpdateUserDetails || !selectedTargetIsEditable) return;
    setManagerSaving(true);
    setActionError(null);
    try {
      const managerUserId = draftManagerId || null;
      const managerChanged = managerUserId !== (selectedTreeUser.manager_user_id ?? null);
      const roleChanged = draftRole !== selectedTreeUser.role;
      if (managerChanged && !canUpdateManagers) {
        throw new Error('Your session cannot update reporting lines.');
      }
      if (roleChanged && !canUpdateRoles) {
        throw new Error('Your session cannot update user roles.');
      }
      if (managerChanged && isBackendSessionEnabled()) {
        await replaceUserManager(selectedTreeUser.user_id, { managerUserId });
      }
      await setUserAccessProfile(selectedTreeUser.user_id, {
        ...(roleChanged ? { role: draftRole } : {}),
        ...(managerChanged ? { manager_user_id: managerUserId } : {}),
      });
      setEditingReportingLines(false);
      setConfirmingManager(false);
      setSavedAt(new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }));
      await loadBackendHierarchy();
    } catch (error) {
      setActionError(error instanceof Error ? error.message : 'Unable to update the reporting hierarchy.');
      setConfirmingManager(false);
    } finally {
      setManagerSaving(false);
    }
  };

  const invalidManagerIds = new Set(flattenHierarchy(selectedTreeNode ?? null).map((node) => node.user.user_id));
  const managerOptions = actorSubtree
    .map((node) => node.user)
    .filter((user) => !invalidManagerIds.has(user.user_id));
  const tabs: Array<{ id: ManagementTab; label: string }> = [
    ...(isAdministrator ? [{ id: 'permissions' as const, label: 'Permissions' }] : []),
    ...(canReadCustomerAccess ? [{ id: 'customers' as const, label: 'Customer access' }] : []),
    ...(!isAdministrator ? [{ id: 'permissions' as const, label: 'Permissions overview' }] : []),
    { id: 'tree', label: 'Management tree' },
  ];

  return (
    <section className="um-workspace">
      <header className="um-heading">
        <div><h1>User Management</h1><p>{isAdministrator ? 'Manage permissions, customer access, and reporting lines.' : 'Manage customer access and review your reporting branch.'}</p></div>
        <span className="um-badge">{isAdministrator ? 'Administrator · Tabbed' : 'Manager session'}</span>
      </header>
      <nav className="um-tabs" aria-label="User management sections">
        {tabs.map((tab) => <button key={tab.id} type="button" className={activeTab === tab.id ? 'active' : ''} onClick={() => { setActiveTab(tab.id); setSearch(''); }}>{tab.label}</button>)}
      </nav>

      {activeTab !== 'tree' && <SearchRow administrator={isAdministrator} search={search} setSearch={setSearch} />}
      {actionError && <div className="um-alert um-alert-error">{actionError}</div>}
      {syncError && <div className="um-alert um-alert-error">{syncError}</div>}
      {hierarchyError && <div className="um-alert um-alert-warning">Live hierarchy unavailable. Showing the local user snapshot. {hierarchyError}</div>}

      {activeTab === 'permissions' && (
        <MatrixCard title="Effective permissions" description="Read-only permissions resolved by the backend for users in your visible reporting hierarchy." badge="Backend resolved" footerLeft={`${filteredUsers.length} users · ${isAdministrator ? 'Recently viewed' : 'You and direct reports'}`} footerRight="Permission grants are managed by the authorization service">
          <table className="um-matrix um-permission-matrix">
            <thead><tr><th>{isAdministrator ? 'Recently viewed' : 'You and direct reports'}</th>{PERMISSION_COLUMNS.map((column) => <th key={column.key}>{column.label}</th>)}</tr></thead>
            <tbody>{filteredUsers.map((user) => <tr key={user.user_id} className={user.user_id === currentUser?.user_id ? 'current' : ''}><td><PersonCell user={user} /></td>{PERMISSION_COLUMNS.map((column) => {
              const granted = user.permissions.includes(column.key);
              return <td key={column.key}><span className={granted ? 'um-granted' : 'um-absent'}>{granted ? 'Granted' : '—'}</span></td>;
            })}</tr>)}</tbody>
          </table>
        </MatrixCard>
      )}

      {activeTab === 'customers' && canReadCustomerAccess && (
        <MatrixCard title="Customer access" description="Customer assignments within the current session scope." badge={`${visibleCustomers.length} customers in scope`} footerLeft={`${filteredUsers.length} ${isAdministrator ? 'users' : 'direct reports'}`} footerRight={`All ${visibleCustomers.length} scoped customers shown`}>
          <table className="um-matrix um-customer-matrix">
            <thead><tr className="um-resource-row"><th>User</th><th colSpan={visibleCustomers.length}>Customers</th></tr><tr><th>{isAdministrator ? 'Recently viewed' : 'Direct reports'}</th>{visibleCustomers.map((customer) => <th key={customer.customerId}>{customer.name}</th>)}</tr></thead>
            <tbody>{!filteredUsers.length && <tr><td className="um-empty" colSpan={visibleCustomers.length + 1}>No direct reports are available in this reporting branch.</td></tr>}{filteredUsers.map((user) => <tr key={user.user_id}><td><PersonCell user={user} /></td>{visibleCustomers.map((customer) => <td key={customer.customerId}><input type="checkbox" checked={(draftCustomers[user.user_id] ?? []).includes(customer.customerId)} disabled={!canUpdateCustomerAccess} onChange={() => toggleCustomer(user.user_id, customer.customerId)} aria-label={`${customer.name} access for ${user.name}`} /></td>)}</tr>)}</tbody>
          </table>
        </MatrixCard>
      )}

      {activeTab === 'customers' && canUpdateCustomerAccess && <SaveBar administrator={isAdministrator} dirty={dirtyUsers.size > 0} saving={saving || isSyncingAccess} savedAt={savedAt} discard={discardChanges} save={() => void saveChanges()} />}

      {activeTab === 'tree' && (
        <div className={`um-tree-layout ${canUpdateUserDetails ? 'with-sidebar' : ''}`}>
          <div className="um-card um-tree-card">
            <div className="um-card-heading"><div><h2>{isAdministrator ? 'Organization hierarchy' : 'Your reporting branch'}</h2><p>{isAdministrator ? 'All reporting branches in your administrator session.' : 'Starts at you and follows your direct-report branches.'}</p></div><span className="um-badge">{hierarchyLoading ? 'Loading snapshot…' : treeVersion ? `Snapshot v${treeVersion}` : isAdministrator ? 'Organization snapshot' : 'Session snapshot'}</span></div>
            <div className="um-tree-controls"><label className="um-search"><span aria-hidden>⌕</span><input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Search by name or email…" /></label><button type="button" className="um-button secondary" onClick={() => setLimitsOpen((open) => !open)}>Display limits</button><div className="um-current-limits"><span>Maximum depth: {maximumDepth} levels</span><span>Maximum nodes per level: {maximumNodes}</span></div></div>
            {limitsOpen && <LimitPanel maximumDepth={maximumDepth} maximumNodes={maximumNodes} setMaximumDepth={setMaximumDepth} setMaximumNodes={setMaximumNodes} close={() => setLimitsOpen(false)} />}
            <HierarchyRows root={hierarchyRoot} search={search} maximumDepth={maximumDepth} maximumNodes={maximumNodes} selectedUserId={selectedTreeNode?.user.user_id} onSelect={setSelectedTreeUserId} />
            {availableDepth !== null && <div className="um-tree-meta">Available depth: {availableDepth} levels</div>}
          </div>
          {canUpdateUserDetails && selectedTreeUser && <UserDetailCard user={selectedTreeUser} manager={selectedManager} reports={selectedReports} editing={editingReportingLines} canEdit={canUpdateUserDetails && selectedTargetIsEditable} canEditRole={canUpdateRoles} canEditManager={canUpdateManagers} draftRole={draftRole} setDraftRole={setDraftRole} draftManagerId={draftManagerId} setDraftManagerId={setDraftManagerId} managerOptions={managerOptions} beginEdit={beginReportingEdit} cancelEdit={() => setEditingReportingLines(false)} confirm={() => setConfirmingManager(true)} />}
        </div>
      )}

      {confirmingManager && selectedTreeUser && <ConfirmDialog user={selectedTreeUser} role={draftRole} manager={users.find((user) => user.user_id === draftManagerId)} saving={managerSaving} cancel={() => setConfirmingManager(false)} confirm={() => void applyManagerChange()} />}
    </section>
  );
}

function SearchRow({ administrator, search, setSearch }: { administrator: boolean; search: string; setSearch: (value: string) => void }) {
  return <div className="um-search-row"><label className="um-search"><span aria-hidden>⌕</span><input value={search} onChange={(event) => setSearch(event.target.value)} placeholder={administrator ? 'Search users by name or email…' : 'Search direct reports by name or email…'} /></label><span className="um-badge">{administrator ? 'Recently viewed' : 'Direct reports'}</span><small>Search replaces the default recent-user list</small></div>;
}

function MatrixCard({ title, description, badge, footerLeft, footerRight, children }: { title: string; description: string; badge: string; footerLeft: string; footerRight: string; children: ReactNode }) {
  return <div className="um-card um-matrix-card"><div className="um-card-heading"><div><h2>{title}</h2><p>{description}</p></div><span className="um-badge">{badge}</span></div><div className="um-table-scroll">{children}</div><div className="um-card-footer"><span>{footerLeft}</span><span>{footerRight}</span></div></div>;
}

function SaveBar({ administrator, dirty, saving, savedAt, discard, save }: { administrator: boolean; dirty: boolean; saving: boolean; savedAt: string | null; discard: () => void; save: () => void }) {
  return <div className="um-save-bar"><span>Changes apply to {administrator ? 'users in your reporting hierarchy' : 'your direct reports'}.</span><div>{savedAt && <small>Saved {savedAt}</small>}<button type="button" className="um-button secondary" onClick={discard} disabled={!dirty}>Discard</button><button type="button" className="um-button primary" onClick={save} disabled={!dirty || saving}>{saving ? 'Saving…' : 'Save changes'}</button></div></div>;
}

function LimitPanel({ maximumDepth, maximumNodes, setMaximumDepth, setMaximumNodes, close }: { maximumDepth: number; maximumNodes: number; setMaximumDepth: React.Dispatch<React.SetStateAction<number>>; setMaximumNodes: React.Dispatch<React.SetStateAction<number>>; close: () => void }) {
  return <div className="um-limit-panel"><h3>Tree display limits</h3><div className="um-limit-fields"><Stepper label="Maximum depth" value={maximumDepth} decrease={() => setMaximumDepth((value) => Math.max(0, value - 1))} increase={() => setMaximumDepth((value) => Math.min(20, value + 1))} /><Stepper label="Maximum nodes per level" value={maximumNodes} decrease={() => setMaximumNodes((value) => Math.max(1, value - 1))} increase={() => setMaximumNodes((value) => Math.min(20, value + 1))} /></div><p>Depth starts at the top user shown. The node cap applies across each level.</p><div className="um-limit-actions"><button type="button" className="um-button secondary" onClick={close}>Cancel</button><button type="button" className="um-button subtle" onClick={close}>Apply limits</button></div></div>;
}

function Stepper({ label, value, decrease, increase }: { label: string; value: number; decrease: () => void; increase: () => void }) {
  return <label>{label}<span className="um-stepper"><button type="button" onClick={decrease}>−</button><strong>{value}</strong><button type="button" onClick={increase}>+</button></span></label>;
}

function HierarchyRows({ root, search, maximumDepth, maximumNodes, selectedUserId, onSelect }: { root: HierarchyNode | null; search: string; maximumDepth: number; maximumNodes: number; selectedUserId?: string; onSelect: (userId: string) => void }) {
  if (!root) return <div className="um-empty">No management hierarchy is available.</div>;
  const term = search.trim().toLowerCase();
  const searchResults = term ? flattenHierarchy(root).filter((node) => `${node.user.name} ${node.user.email}`.toLowerCase().includes(term)) : null;
  if (searchResults) return <div className="um-tree-rows">{searchResults.length ? searchResults.map((node) => <TreeRow key={node.user.user_id} node={node} selected={node.user.user_id === selectedUserId} onSelect={onSelect} />) : <div className="um-empty">No users match this hierarchy search.</div>}</div>;

  const rows: ReactNode[] = [];
  const render = (node: HierarchyNode) => {
    rows.push(<TreeRow key={node.user.user_id} node={node} selected={node.user.user_id === selectedUserId} onSelect={onSelect} />);
    if (node.depth >= maximumDepth) {
      if (node.directReportCount) rows.push(<OverflowRow key={`${node.user.user_id}-depth`} depth={node.depth + 1} label={`Show ${node.directReportCount} report${node.directReportCount === 1 ? '' : 's'}`} note="Depth limit" />);
      return;
    }
    const visible = node.children.slice(0, maximumNodes);
    visible.forEach(render);
    const hidden = node.children.length - visible.length;
    if (hidden > 0) rows.push(<OverflowRow key={`${node.user.user_id}-nodes`} depth={node.depth + 1} label={`Show ${hidden} more at level ${node.depth + 1}`} note={`Level ${node.depth + 1} limit`} />);
  };
  render(root);
  return <div className="um-tree-rows">{rows}</div>;
}

function TreeRow({ node, selected, onSelect }: { node: HierarchyNode; selected: boolean; onSelect: (userId: string) => void }) {
  return <button type="button" className={`um-tree-row ${selected ? 'selected' : ''}`} style={{ '--tree-depth': node.depth } as CSSProperties} onClick={() => onSelect(node.user.user_id)}>{node.depth > 0 && <span className="um-branch" aria-hidden>└</span>}<PersonCell user={node.user} /><span className="um-tree-detail">{node.user.role === 'admin' ? 'Organization administrator' : `${node.children.length} direct report${node.children.length === 1 ? '' : 's'}`}</span></button>;
}

function OverflowRow({ depth, label, note }: { depth: number; label: string; note: string }) {
  return <div className="um-overflow-row" style={{ '--tree-depth': depth } as CSSProperties}><span className="um-overflow-line" /><button type="button" className="um-button subtle">{label}</button><small>{note}</small></div>;
}

function UserDetailCard({ user, manager, reports, editing, canEdit, canEditRole, canEditManager, draftRole, setDraftRole, draftManagerId, setDraftManagerId, managerOptions, beginEdit, cancelEdit, confirm }: { user: SessionUser; manager?: SessionUser; reports: SessionUser[]; editing: boolean; canEdit: boolean; canEditRole: boolean; canEditManager: boolean; draftRole: Role; setDraftRole: (value: Role) => void; draftManagerId: string; setDraftManagerId: (value: string) => void; managerOptions: SessionUser[]; beginEdit: () => void; cancelEdit: () => void; confirm: () => void }) {
  const allowedRoles: readonly Role[] = user.role === 'admin' ? ['admin', 'user'] : ['user'];
  return <aside className="um-card um-detail-card">{!editing ? <><div className="um-detail-heading"><h2>User details</h2><span className="um-badge">{user.role === 'admin' ? 'Administrator' : 'User'}</span></div><dl><div><dt>Name</dt><dd>{user.name}</dd></div><div><dt>Email</dt><dd>{user.email}</dd></div><div><dt>Manager</dt><dd>{manager?.name ?? 'No direct manager'}</dd></div><div><dt>Direct reports</dt><dd>{reports.map((report) => report.name).join(' · ') || 'None'}</dd></div></dl><div className="um-detail-actions">{canEdit ? <button type="button" className="um-button primary" onClick={beginEdit}>Edit user</button> : <small>User details are read-only for this session.</small>}</div></> : <><div className="um-detail-heading"><h2>Edit user</h2></div><RoleSelector value={draftRole} onChange={setDraftRole} disabled={!canEditRole} options={allowedRoles} /><label className="um-field">Manager<select value={draftManagerId} disabled={!canEditManager} onChange={(event) => setDraftManagerId(event.target.value)}>{managerOptions.map((candidate) => <option key={candidate.user_id} value={candidate.user_id}>{candidate.name}</option>)}</select></label><label className="um-field">Direct reports<div className="um-token-field">{reports.map((report) => report.name).join(' · ') || 'No direct reports'}</div></label><p className="um-editor-note">Review the role and reporting changes before saving.</p><div className="um-detail-actions split"><button type="button" className="um-button secondary" onClick={cancelEdit}>Cancel</button><button type="button" className="um-button primary" onClick={confirm}>Review changes</button></div></>}</aside>;
}

function ConfirmDialog({ user, role, manager, saving, cancel, confirm }: { user: SessionUser; role: Role; manager?: SessionUser; saving: boolean; cancel: () => void; confirm: () => void }) {
  return <div className="um-dialog-backdrop" role="presentation"><div className="um-dialog" role="dialog" aria-modal="true" aria-labelledby="manager-confirm-title"><h2 id="manager-confirm-title">Confirm user changes</h2><p>Set {user.name}&apos;s role to {role === 'admin' ? 'Administrator' : 'User'} and manager to {manager?.name ?? 'no direct manager'}?</p><div><button type="button" className="um-button secondary" onClick={cancel} disabled={saving}>Cancel</button><button type="button" className="um-button primary" onClick={confirm} disabled={saving}>{saving ? 'Saving…' : 'Confirm changes'}</button></div></div></div>;
}

export default UserPermissionManager;
