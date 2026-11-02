import { useEffect } from 'react';
import { Link, Route, Routes, useLocation } from 'react-router-dom';
import { AdminLayout, RequireUser, StoreLayout } from './components/layouts';
import { Storefront } from './pages/Storefront';
import { ProductDetail } from './pages/ProductDetail';
import { Account } from './pages/Account';
import { CartPage } from './pages/Cart';
import { CheckoutPage } from './pages/Checkout';
import { AdminCatalog } from './pages/AdminCatalog';
import { AdminInventory } from './pages/AdminInventory';

function RouteFocus() {
  const location = useLocation();
  useEffect(() => {
    window.scrollTo(0, 0);
    const main = document.getElementById('main');
    main?.setAttribute('tabindex', '-1');
    main?.focus({ preventScroll: true });
    document.title = `${location.pathname.startsWith('/admin') ? 'Studio' : 'Collection'} — CommerceCore`;
  }, [location.pathname]);
  return null;
}
export function App() {
  return (
    <>
      <RouteFocus />
      <Routes>
        <Route element={<StoreLayout />}>
          <Route index element={<Storefront />} />
          <Route path="products/:id" element={<ProductDetail />} />
          <Route path="account" element={<Account />} />
          <Route element={<RequireUser />}>
            <Route path="cart" element={<CartPage />} />
            <Route path="checkout" element={<CheckoutPage />} />
          </Route>
          <Route
            path="*"
            element={
              <div className="empty">
                <h1>Page not found.</h1>
                <Link to="/">Return to the collection →</Link>
              </div>
            }
          />
        </Route>
        <Route element={<RequireUser admin />}>
          <Route element={<AdminLayout />}>
            <Route
              path="admin/products"
              element={<AdminCatalog key="products" kind="products" />}
            />
            <Route
              path="admin/categories"
              element={<AdminCatalog key="categories" kind="categories" />}
            />
            <Route path="admin/inventory" element={<AdminInventory />} />
          </Route>
        </Route>
      </Routes>
    </>
  );
}
