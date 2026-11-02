import { useState } from 'react';
import { Link, NavLink, Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '../auth/AuthProvider';
import { ShoppingAssistant } from './ShoppingAssistant';

export function StoreLayout() {
  const { user } = useAuth();
  return (
    <>
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <header className="store-header">
        <Link className="wordmark" to="/">
          commercecore
        </Link>
        <nav aria-label="Store navigation">
          <NavLink to="/" end>
            Collection
          </NavLink>
          <NavLink to="/cart">Shopping bag</NavLink>
          <NavLink to="/account">{user ? 'My account' : 'Sign in'}</NavLink>
          {user?.roles.includes('ADMIN') && <Link to="/admin/products">Studio ↗</Link>}
        </nav>
      </header>
      <main id="main" className="store-main">
        <Outlet />
      </main>
      <footer className="store-footer">
        <Link className="wordmark" to="/">
          commercecore
        </Link>
        <span>A considered catalog. A clear experience.</span>
        <span>Development · Stripe test mode</span>
      </footer>
      <ShoppingAssistant key={user?.id ?? 'anonymous'} signedIn={!!user} />
    </>
  );
}
export function RequireUser({ admin = false }: { admin?: boolean }) {
  const { user } = useAuth();
  const location = useLocation();
  if (!user)
    return <Navigate to="/account" state={{ from: location.pathname + location.search }} replace />;
  if (admin && !user.roles.includes('ADMIN'))
    return (
      <div className="empty">
        <h1>Access restricted</h1>
        <p>This workspace requires an administrator account.</p>
        <Link to="/">Back to the collection</Link>
      </div>
    );
  return <Outlet />;
}
export function AdminLayout() {
  const { user } = useAuth();
  const [open, setOpen] = useState(false);
  return (
    <div className="admin-shell">
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <aside
        id="admin-navigation"
        className={`sidebar ${open ? 'open' : ''}`}
        onKeyDown={(event) => {
          if (event.key === 'Escape') setOpen(false);
        }}
      >
        <Link className="wordmark" to="/">
          commercecore
        </Link>
        <span className="workspace-label">CATALOG WORKSPACE</span>
        <nav aria-label="Administration" onClick={() => setOpen(false)}>
          <NavLink to="/admin/products">Products</NavLink>
          <NavLink to="/admin/categories">Categories</NavLink>
          <NavLink to="/admin/inventory">Inventory</NavLink>
        </nav>
        <div className="sidebar-bottom">
          <Link to="/">↗ Visit storefront</Link>
          <Link to="/account">Account & sign out</Link>
        </div>
      </aside>
      <div className="admin-body">
        <header className="admin-topbar">
          <button
            className="button secondary mobile-menu"
            aria-expanded={open}
            aria-controls="admin-navigation"
            onClick={() => setOpen(!open)}
          >
            Menu
          </button>
          <span className="eyebrow">CommerceCore / Studio</span>
          <Link className="identity" to="/account">
            <span className="avatar">{user?.email.slice(0, 2).toUpperCase()}</span>
            <span>
              {user?.email}
              <small>Administrator</small>
            </span>
          </Link>
        </header>
        <main id="main" className="admin-main">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
