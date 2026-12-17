import { useEffect, useMemo, useState } from 'react';
import {
  fetchDashboardOverview,
  isBackendDashboardEnabled,
  type DashboardActivityResponse,
  type DashboardApprovalResponse,
  type DashboardHealthResponse,
  type DashboardMetricResponse,
  type DashboardOverviewResponse,
  type DashboardProductResponse,
  type DashboardUsagePointResponse,
} from '../../../services/backendApi';
import '../dashboard.css';

const METRIC_LABELS = [
  ['active-products', 'Active products'],
  ['active-customers', 'Active customers'],
  ['connected-vehicles', 'Connected vehicles'],
  ['pending-requests', 'Pending requests'],
  ['data-streams', 'Data streams'],
] as const;

const EMPTY_DASHBOARD: DashboardOverviewResponse = {
  metrics: METRIC_LABELS.map(([id, label]) => ({ id, label, value: null, trend: null, trendDirection: null })),
  productHealth: [],
  usage: [],
  topProducts: [],
  recentActivity: [],
  pendingApprovals: [],
};

type LoadState = 'idle' | 'loading' | 'ready' | 'error';

export default function DashboardPage() {
  const [dashboard, setDashboard] = useState<DashboardOverviewResponse>(EMPTY_DASHBOARD);
  const dashboardApiEnabled = isBackendDashboardEnabled();
  const [loadState, setLoadState] = useState<LoadState>(() => dashboardApiEnabled ? 'loading' : 'idle');
  const [query, setQuery] = useState('');

  useEffect(() => {
    if (!dashboardApiEnabled) return;

    const controller = new AbortController();
    fetchDashboardOverview(controller.signal)
      .then((response) => {
        setDashboard(response);
        setLoadState('ready');
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        console.warn('Dashboard overview could not be loaded.', error);
        setLoadState('error');
      });

    return () => controller.abort();
  }, [dashboardApiEnabled]);

  const normalizedQuery = query.trim().toLocaleLowerCase();
  const filteredProducts = useMemo(
    () => dashboard.topProducts.filter((product) => (
      !normalizedQuery
      || product.name.toLocaleLowerCase().includes(normalizedQuery)
      || product.domain.toLocaleLowerCase().includes(normalizedQuery)
    )),
    [dashboard.topProducts, normalizedQuery],
  );

  return (
    <section className="marketplace-dashboard" aria-labelledby="dashboard-title">
      <DashboardHeading query={query} onQueryChange={setQuery} loadState={loadState} />

      <div className="dashboard-metric-grid" aria-label="Marketplace summary">
        {mergeMetrics(dashboard.metrics).map((metric) => <MetricCard key={metric.id} metric={metric} />)}
      </div>

      <div className="dashboard-layout">
        <div className="dashboard-primary-column">
          <div className="dashboard-insight-grid">
            <ProductHealthPanel rows={dashboard.productHealth} />
            <MarketplaceUsagePanel points={dashboard.usage} />
          </div>
          <TopProductsPanel products={filteredProducts} hasQuery={Boolean(normalizedQuery)} />
        </div>

        <aside className="dashboard-secondary-column" aria-label="Dashboard activity">
          <RecentActivityPanel items={dashboard.recentActivity} />
          <PendingApprovalsPanel items={dashboard.pendingApprovals} />
        </aside>
      </div>
    </section>
  );
}

function mergeMetrics(metrics: DashboardMetricResponse[]): DashboardMetricResponse[] {
  const byId = new Map(metrics.map((metric) => [metric.id, metric]));
  return METRIC_LABELS.map(([id, label]) => byId.get(id) ?? {
    id,
    label,
    value: null,
    trend: null,
    trendDirection: null,
  });
}

function DashboardHeading({
  query,
  onQueryChange,
  loadState,
}: {
  query: string;
  onQueryChange: (value: string) => void;
  loadState: LoadState;
}) {
  return (
    <header className="dashboard-heading">
      <div>
        <p className="dashboard-eyebrow">Marketplace overview</p>
        <h1 id="dashboard-title">Dashboard</h1>
        <p>What needs attention today?</p>
      </div>
      <div className="dashboard-heading-actions">
        <label className="dashboard-search">
          <span aria-hidden="true">⌕</span>
          <input
            type="search"
            value={query}
            onChange={(event) => onQueryChange(event.target.value)}
            placeholder="Search products or domains"
          />
        </label>
        <span className={`dashboard-data-status ${loadState}`}>
          {loadState === 'loading' && 'Loading data'}
          {loadState === 'error' && 'Data unavailable'}
          {loadState === 'ready' && 'Data connected'}
          {loadState === 'idle' && 'Awaiting API connection'}
        </span>
      </div>
    </header>
  );
}

function MetricCard({ metric }: { metric: DashboardMetricResponse }) {
  const hasValue = metric.value !== null && metric.value !== '';
  return (
    <article className="dashboard-card dashboard-metric-card">
      <p>{metric.label}</p>
      <strong>{hasValue ? metric.value : '—'}</strong>
      <span className={metric.trendDirection ?? 'neutral'}>{metric.trend ?? 'No data available'}</span>
    </article>
  );
}

function ProductHealthPanel({ rows }: { rows: DashboardHealthResponse[] }) {
  return (
    <Panel title="Product health" action="View all products">
      {rows.length ? (
        <div className="dashboard-health-list">
          {rows.map((row) => (
            <div className="dashboard-health-row" key={row.status}>
              <span>{row.status}</span><strong>{row.count.toLocaleString()}</strong>
            </div>
          ))}
        </div>
      ) : <EmptyState label="No product health data" detail="Health totals will appear when the dashboard API is connected." />}
    </Panel>
  );
}

function MarketplaceUsagePanel({ points }: { points: DashboardUsagePointResponse[] }) {
  return (
    <Panel title="Marketplace usage" meta="Last 30 days">
      {points.length ? (
        <div className="dashboard-api-visual" role="img" aria-label={`${points.length} marketplace usage data points are available for chart rendering`}>
          <span>Usage data received</span>
          <strong>{points.length} points</strong>
        </div>
      ) : <EmptyState label="No usage data" detail="The usage visualization will render after the API returns time-series data." visual />}
    </Panel>
  );
}

function TopProductsPanel({ products, hasQuery }: { products: DashboardProductResponse[]; hasQuery: boolean }) {
  return (
    <Panel title="Top products by usage" action="View all products" className="dashboard-products-panel">
      <div className="dashboard-table-wrap">
        <table className="dashboard-table">
          <thead><tr><th>Product</th><th>Domain</th><th>Customers</th><th>Usage events</th><th>Health</th></tr></thead>
          <tbody>
            {products.map((product) => (
              <tr key={product.id}>
                <td>{product.name}</td><td>{product.domain}</td><td>{product.customerCount.toLocaleString()}</td>
                <td>{product.usageEvents.toLocaleString()}</td><td>{product.health}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {!products.length && <EmptyState label={hasQuery ? 'No matching products' : 'No product usage data'} detail={hasQuery ? 'Try a different product or domain.' : 'Product rankings will appear when usage data is available.'} />}
      </div>
    </Panel>
  );
}

function RecentActivityPanel({ items }: { items: DashboardActivityResponse[] }) {
  return (
    <Panel title="Recent activity" action="View all" className="dashboard-feed-panel">
      {items.length ? (
        <ul className="dashboard-feed">
          {items.map((item) => <li key={item.id}><strong>{item.title}</strong><span>{item.actor} · {item.occurredAt}</span></li>)}
        </ul>
      ) : <EmptyState label="No recent activity" detail="Marketplace events will appear here." />}
    </Panel>
  );
}

function PendingApprovalsPanel({ items }: { items: DashboardApprovalResponse[] }) {
  return (
    <Panel title="Pending approvals" action="View all" className="dashboard-approval-panel">
      {items.length ? (
        <ul className="dashboard-approval-list">
          {items.map((item) => <li key={item.id}><strong>{item.count}</strong><span><b>{item.category}</b><small>{item.summary}</small></span></li>)}
        </ul>
      ) : <EmptyState label="No pending approvals" detail="Requests requiring review will appear here." />}
    </Panel>
  );
}

function Panel({
  title,
  action,
  meta,
  className = '',
  children,
}: {
  title: string;
  action?: string;
  meta?: string;
  className?: string;
  children: React.ReactNode;
}) {
  return (
    <article className={`dashboard-card dashboard-panel ${className}`.trim()}>
      <header className="dashboard-panel-header">
        <div><h2>{title}</h2>{meta && <span>{meta}</span>}</div>
        {action && <button type="button" disabled>{action}<span aria-hidden="true">→</span></button>}
      </header>
      <div className="dashboard-panel-body">{children}</div>
    </article>
  );
}

function EmptyState({ label, detail, visual = false }: { label: string; detail: string; visual?: boolean }) {
  return (
    <div className={`dashboard-empty-state ${visual ? 'visual' : ''}`}>
      <span className="dashboard-empty-icon" aria-hidden="true">{visual ? '⌁' : '· · ·'}</span>
      <strong>{label}</strong>
      <p>{detail}</p>
    </div>
  );
}
