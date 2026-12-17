import type { SessionUser } from '../context/UserContext';

export interface SessionMeResponse {
  userId: string;
  name: string;
  role: SessionUser['role'];
  status: SessionUser['status'];
  effectiveRoles: string[];
  effectivePermissions: string[];
  managedCustomerIds: string[];
}

export interface BackendAccessUser {
  userId: string;
  name: string;
  email: string;
  managerUserId: string | null;
  role: SessionUser['role'];
  permissions: string[];
  status: SessionUser['status'];
}

export interface UpdateUserCustomersRequest {
  customerIds: string[];
}

export interface UpdateUserRoleRequest {
  role: 'user' | 'admin';
}

export interface UpdateUserManagerRequest {
  managerUserId: string | null;
}

export interface DevUserSummaryResponse {
  userId: string;
  organizationId: string;
  displayName: string;
  email: string | null;
  status: string;
  role: SessionUser['role'];
  permissions: string[];
  managerUserId: string | null;
  managedCustomerIds: string[];
}

export interface DevSessionRequest {
  userId: string;
}

export interface DevSessionResponse {
  authenticated: boolean;
  userId: string;
  organizationId: string;
  displayName: string;
  status: string;
  role: SessionUser['role'];
  effectiveRoles: string[];
  effectivePermissions: string[];
  managedCustomerIds: string[];
  issuedAt: string;
}

export interface MeContextResponse {
  userId: string;
  organizationId: string;
  role: SessionUser['role'];
  effectiveRoles: string[];
  effectivePermissions: string[];
  managedCustomerIds: string[];
  treeId: string;
  treeVersion: number;
  managerUserId: string | null;
  directReportUserIds: string[];
  peerUserIds: string[];
  pathToRootUserIds: string[];
}

export interface ManagementTreeNodeResponse {
  userId: string;
  displayName: string;
  email: string;
  status: SessionUser['status'];
  role: SessionUser['role'];
  managerUserId: string | null;
  depth: number;
  directReportCount: number;
  hasMoreChildren: boolean;
  children: ManagementTreeNodeResponse[];
}

export interface ManagementTreeViewResponse {
  viewerUserId: string;
  viewType: 'administrator' | 'manager';
  treeId: string;
  treeVersion: number;
  rootUserId: string;
  requestedDepth: number;
  availableDepth: number;
  root: ManagementTreeNodeResponse;
}

export interface DashboardMetricResponse {
  id: string;
  label: string;
  value: string | number | null;
  trend: string | null;
  trendDirection: 'up' | 'down' | 'neutral' | null;
}

export interface DashboardHealthResponse {
  status: string;
  count: number;
}

export interface DashboardUsagePointResponse {
  timestamp: string;
  value: number;
}

export interface DashboardProductResponse {
  id: string;
  name: string;
  domain: string;
  customerCount: number;
  usageEvents: number;
  health: string;
}

export interface DashboardActivityResponse {
  id: string;
  title: string;
  actor: string;
  occurredAt: string;
}

export interface DashboardApprovalResponse {
  id: string;
  category: string;
  count: number;
  summary: string;
}

export interface DashboardOverviewResponse {
  metrics: DashboardMetricResponse[];
  productHealth: DashboardHealthResponse[];
  usage: DashboardUsagePointResponse[];
  topProducts: DashboardProductResponse[];
  recentActivity: DashboardActivityResponse[];
  pendingApprovals: DashboardApprovalResponse[];
}

export interface LocalVinAccessRecordPayload {
  vehicleId: string;
  customerId: string;
  pendingCustomerId: unknown;
  testvehicle: boolean;
  vin: string;
  name: string;
  make: string | null;
  model: string | null;
  year: string | null;
  timestamp: string;
  uploaderUserId: string | null;
}

export interface UploadLocalVinAccessResponse {
  insertedCount: number;
}

interface CsrfTokenResponse {
  headerName: string;
  token: string;
}

export function isBackendSessionEnabled(): boolean {
  return String(import.meta.env.VITE_USE_BACKEND_SESSION ?? '').toLowerCase() === 'true';
}

export function isBackendCustomerAccessFlowEnabled(): boolean {
  return String(import.meta.env.VITE_USE_BACKEND_CUSTOMER_ACCESS_FLOW ?? '').toLowerCase() === 'true';
}

export function isBackendDashboardEnabled(): boolean {
  return String(import.meta.env.VITE_USE_BACKEND_DASHBOARD ?? '').toLowerCase() === 'true';
}

function getApiBaseUrl(): string {
  const baseUrl = import.meta.env.VITE_BACKEND_API_BASE_URL;
  return baseUrl?.trim() || 'http://localhost:8080';
}

function requiresCsrfToken(method: string | undefined): boolean {
  return ['POST', 'PUT', 'PATCH', 'DELETE'].includes((method ?? 'GET').toUpperCase());
}

async function fetchCsrfToken(): Promise<CsrfTokenResponse> {
  const response = await fetch(`${getApiBaseUrl()}/api/v1/security/csrf`, {
    method: 'GET',
    credentials: 'include',
    headers: {
      Accept: 'application/json',
    },
  });

  if (!response.ok) {
    const body = await response.text();
    throw new Error(`Backend CSRF ${response.status}: ${body || response.statusText}`);
  }

  return (await response.json()) as CsrfTokenResponse;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const csrfToken = requiresCsrfToken(init?.method) ? await fetchCsrfToken() : null;
  const response = await fetch(`${getApiBaseUrl()}${path}`, {
    credentials: 'include',
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(csrfToken ? { [csrfToken.headerName]: csrfToken.token } : {}),
      ...(init?.headers ?? {}),
    },
  });

  if (!response.ok) {
    const body = await response.text();
    throw new Error(`Backend API ${response.status}: ${body || response.statusText}`);
  }

  return (await response.json()) as T;
}

export async function fetchSessionMe(userId?: string): Promise<SessionMeResponse> {
  const headers: HeadersInit = userId ? { 'x-user-id': userId } : {};
  return request<SessionMeResponse>('/api/v1/session/me', { method: 'GET', headers });
}

export async function fetchUsers(): Promise<BackendAccessUser[]> {
  return request<BackendAccessUser[]>('/api/v1/users', { method: 'GET' });
}

export async function fetchUserCustomers(userId: string): Promise<string[]> {
  return request<string[]>(`/api/v1/users/${encodeURIComponent(userId)}/customers`, { method: 'GET' });
}

export async function replaceUserCustomers(userId: string, payload: UpdateUserCustomersRequest): Promise<string[]> {
  return request<string[]>(`/api/v1/users/${encodeURIComponent(userId)}/customers`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  });
}

export async function replaceUserRole(userId: string, payload: UpdateUserRoleRequest): Promise<DevUserSummaryResponse> {
  return request<DevUserSummaryResponse>(`/api/v1/users/${encodeURIComponent(userId)}/role`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  });
}

export async function replaceUserManager(userId: string, payload: UpdateUserManagerRequest): Promise<DevUserSummaryResponse> {
  return request<DevUserSummaryResponse>(`/api/v1/users/${encodeURIComponent(userId)}/manager`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  });
}

export async function fetchDevUsers(): Promise<DevUserSummaryResponse[]> {
  return request<DevUserSummaryResponse[]>('/api/v1/dev/users', { method: 'GET' });
}

export async function createDevSession(payload: DevSessionRequest): Promise<DevSessionResponse> {
  return request<DevSessionResponse>('/api/v1/dev/session', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export async function fetchMeContext(): Promise<MeContextResponse> {
  return request<MeContextResponse>('/api/v1/me/context', { method: 'GET' });
}

export async function fetchManagementTree(depth?: number): Promise<ManagementTreeViewResponse> {
  const query = depth === undefined ? '' : `?depth=${encodeURIComponent(String(depth))}`;
  return request<ManagementTreeViewResponse>(`/api/v1/management-tree${query}`, { method: 'GET' });
}

export async function fetchDashboardOverview(signal?: AbortSignal): Promise<DashboardOverviewResponse> {
  return request<DashboardOverviewResponse>('/api/v1/dashboard', { method: 'GET', signal });
}

export async function uploadLocalVinRecords(
  records: LocalVinAccessRecordPayload[],
): Promise<UploadLocalVinAccessResponse> {
  return request<UploadLocalVinAccessResponse>('/api/v1/local-vin-access', {
    method: 'POST',
    body: JSON.stringify({ records }),
  });
}
