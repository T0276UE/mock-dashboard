import './App.css';
import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import NavBar from './app/components/NavBar';
import ProfileButton from './app/components/ProfileButton';
import UserSelector from './app/components/UserSelector';
import { useUser } from './context/UserContext.tsx';
import { routes } from './navigation/routes';
import LandingPage from './features/landing/pages/LandingPage';
import DashboardPage from './features/dashboard/pages/DashboardPage';
import CustomersPage from './features/customers/pages/CustomersPage';
import CustomerDetailPage from './features/customers/pages/CustomerDetailPage';
import ProductsPage from './features/products/pages/ProductsPage';
import VehiclesPage from './features/vehicles/pages/VehiclesPage';
import CompatibilityPage from './features/compatibility/pages/CompatibilityPage';
import ManagementPage from './features/management/pages/ManagementPage';
import ProfilePage from './features/profile/pages/ProfilePage';
import { hasAccess, hasPermission, PERMISSIONS } from './navigation/permissions';
import { userCanViewCustomer } from './features/management/components/rolePermissions';

const pageMap = {
  '/': DashboardPage,
  '/customers': CustomersPage,
  '/products': ProductsPage,
  '/vehicles': VehiclesPage,
  '/compatibility': CompatibilityPage,
  '/management': ManagementPage,
  '/profile': ProfilePage,
};

function App() {
  const [path, setPath] = useState(() => window.location.pathname);
  const [isNavPinned, setIsNavPinned] = useState(false);
  const [isNavHovered, setIsNavHovered] = useState(false);
  const { currentUser, effectivePermissions, isLoading } = useUser();

  useEffect(() => {
    const handleRouteChange = () => setPath(window.location.pathname);
    window.addEventListener('popstate', handleRouteChange);
    window.addEventListener('app:route-change', handleRouteChange as EventListener);

    return () => {
      window.removeEventListener('popstate', handleRouteChange);
      window.removeEventListener('app:route-change', handleRouteChange as EventListener);
    };
  }, []);

  const currentPath = path === '/' ? '/' : path.replace(/\/+$/, '') || '/';
  
  // Check for dynamic customer detail route
  const customerMatch = currentPath.match(/^\/customer\/(.+)$/);
  const customerId = customerMatch ? customerMatch[1] : null;
  
  let PageComponent = LandingPage;
  const isNavExpanded = isNavPinned || isNavHovered;

  const renderAppShell = (content: ReactNode) => (
    <div className="app-shell">
      <NavBar
        userPermissions={effectivePermissions}
        expanded={isNavExpanded}
        pinned={isNavPinned}
        onHoverChange={setIsNavHovered}
        onTogglePinned={() => setIsNavPinned((prev) => !prev)}
      />
      <div className={`app-main ${isNavExpanded ? 'app-main-expanded' : ''}`}>
        <nav className="app-topbar">
          <div className="app-title">CV Data Marketplace</div>
          <div className="app-account-controls">
            <UserSelector />
            {hasPermission(effectivePermissions, PERMISSIONS.profileRead) && <ProfileButton />}
          </div>
        </nav>
        <main className="app-content">{content}</main>
      </div>
    </div>
  );

  if (isLoading) {
    return renderAppShell(<div className="access-loading">Loading your marketplace access…</div>);
  }
  
  if (customerId) {
    const canReadCustomers = hasPermission(effectivePermissions, PERMISSIONS.customersRead)
      && userCanViewCustomer(currentUser, customerId);
    return renderAppShell(canReadCustomers
      ? <CustomerDetailPage customerId={customerId} />
      : <AccessDenied />);
  }
  
  const matchedRoute = routes.find((route) => route.path === currentPath);
  PageComponent = matchedRoute ? (pageMap[matchedRoute.path as keyof typeof pageMap] ?? LandingPage) : LandingPage;

  return renderAppShell(matchedRoute && !hasAccess(effectivePermissions, matchedRoute)
    ? <AccessDenied />
    : <PageComponent />);
}

function AccessDenied() {
  return (
    <section className="access-denied" role="alert">
      <p>Access restricted</p>
      <h1>You do not have permission to view this page.</h1>
      <span>Ask an administrator to grant the required marketplace permission.</span>
    </section>
  );
}

export default App
