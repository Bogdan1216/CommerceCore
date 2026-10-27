import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from './auth/AuthProvider';
import { App } from './App';
import './styles.css';

// Stripe redirect parameters may contain a client secret; remove them before rendering.
const url = new URL(window.location.href);
for (const key of ['payment_intent', 'payment_intent_client_secret', 'redirect_status'])
  url.searchParams.delete(key);
window.history.replaceState(null, '', url.pathname + url.search + url.hash);

const queryClient = new QueryClient({
  defaultOptions: { queries: { retry: false, staleTime: 15_000 }, mutations: { retry: false } },
});
createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AuthProvider>
          <App />
        </AuthProvider>
      </BrowserRouter>
    </QueryClientProvider>
  </StrictMode>,
);
