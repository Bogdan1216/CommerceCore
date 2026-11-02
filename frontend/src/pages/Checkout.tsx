import { useMemo, useState, type FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Elements, PaymentElement, useElements, useStripe } from '@stripe/react-stripe-js';
import { loadStripe } from '@stripe/stripe-js/pure';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthProvider';
import { checkoutApi } from '../api/operations';
import { ApiError } from '../api/client';
import { money } from '../api/codec';
import type { CheckoutInitiation } from '../api/types';
import { cartStorageKey } from '../hooks/useCart';
import { Failure, Notice } from '../components/ui';

interface Attempt {
  cartId: string;
  key: string;
  checkoutId?: string;
}
const stripeKey: string = import.meta.env.VITE_STRIPE_PUBLISHABLE_KEY ?? '';
const terminal = new Set(['COMPLETED', 'FAILED', 'COMPENSATION_REQUIRED', 'FULFILLMENT_REQUIRED']);

function PaymentForm({ confirmed }: { confirmed: () => void }) {
  const stripe = useStripe();
  const elements = useElements();
  const [pending, setPending] = useState(false);
  const [ready, setReady] = useState(false);
  const [error, setError] = useState('');
  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!stripe || !elements || !ready || pending) return;
    setPending(true);
    setError('');
    try {
      const submission = await elements.submit();
      if (submission.error) {
        setError('Check the payment details before confirming.');
        return;
      }
      const result = await stripe.confirmPayment({
        elements,
        confirmParams: { return_url: `${window.location.origin}/checkout` },
        redirect: 'if_required',
      });
      if (result.error)
        setError(
          'Payment was not confirmed. Check the payment details and current status before trying again.',
        );
      else confirmed();
    } catch {
      setError(
        'Payment outcome is unknown. Check the existing checkout status before trying again.',
      );
    } finally {
      setPending(false);
    }
  }
  return (
    <form onSubmit={submit}>
      <PaymentElement
        onReady={() => setReady(true)}
        onLoadError={() => {
          setReady(false);
          setError(
            'Payment details could not load. Keep this checkout and retry payment setup with the same key.',
          );
        }}
      />
      {error && <Notice error>{error}</Notice>}
      <button className="button full" disabled={pending || !ready || !stripe || !elements}>
        {pending ? 'Confirming…' : 'Confirm test payment'}
      </button>
      <p className="fine-print">
        Use Stripe sandbox payment details only. Backend fulfillment is verified separately.
      </p>
    </form>
  );
}

export function CheckoutPage() {
  const { user } = useAuth();
  const [stripePromise] = useState(() =>
    stripeKey.startsWith('pk_test_') ? loadStripe(stripeKey) : null,
  );
  const storageKey = `commercecore.checkout.${user?.id}`;
  const [attempt, setAttempt] = useState<Attempt | null>(() => {
    try {
      const raw: unknown = JSON.parse(sessionStorage.getItem(storageKey) ?? 'null');
      if (
        raw &&
        typeof raw === 'object' &&
        'key' in raw &&
        typeof raw.key === 'string' &&
        'cartId' in raw &&
        typeof raw.cartId === 'string'
      )
        return raw as Attempt;
    } catch {
      /* A corrupted local reference is not an authenticated session. */
    }
    return null;
  });
  const [initiation, setInitiation] = useState<CheckoutInitiation | null>(null);
  const [error, setError] = useState<unknown>();
  const [pending, setPending] = useState(false);
  const [confirmed, setConfirmed] = useState(false);
  const [pollStarted, setPollStarted] = useState(Date.now());
  const options = useMemo(
    () =>
      initiation
        ? {
            clientSecret: initiation.clientSecret,
            appearance: {
              theme: 'stripe' as const,
              variables: { colorPrimary: '#292e23', borderRadius: '4px' },
            },
          }
        : null,
    [initiation],
  );
  const status = useQuery({
    queryKey: ['checkout', user?.id, attempt?.checkoutId],
    queryFn: () => checkoutApi.get(attempt!.checkoutId!),
    enabled: !!attempt?.checkoutId,
    retry: false,
    refetchInterval: (query) => {
      if (query.state.data && terminal.has(query.state.data.status)) return false;
      return Date.now() - pollStarted < 120_000
        ? Math.min(10_000, 2000 + query.state.dataUpdateCount * 1000)
        : false;
    },
  });
  const current = status.data ?? initiation;
  const payment = useQuery({
    queryKey: ['payment', current?.paymentAttemptId],
    queryFn: () => checkoutApi.payment(current!.paymentAttemptId!),
    enabled:
      !!current?.paymentAttemptId &&
      !['FAILED', 'COMPENSATION_REQUIRED', 'PLANNED', 'INVENTORY_RESERVED'].includes(
        current.status,
      ),
    retry: false,
    refetchInterval: (query) =>
      !terminal.has(current?.status ?? '') &&
      query.state.data?.status !== 'FAILED' &&
      Date.now() - pollStarted < 120_000
        ? 5000
        : false,
  });
  const order = useQuery({
    queryKey: ['order', current?.orderId, current?.status],
    queryFn: () => checkoutApi.order(current!.orderId!),
    enabled:
      !!current?.orderId &&
      !['FAILED', 'COMPENSATION_REQUIRED', 'PLANNED', 'INVENTORY_RESERVED'].includes(
        current.status,
      ),
    retry: false,
  });

  async function initiate() {
    const cartId =
      attempt?.cartId ?? (user ? sessionStorage.getItem(cartStorageKey(user.id)) : null);
    if (!cartId) {
      setError(new Error('Your bag is empty. Add a product before checking out.'));
      return;
    }
    const chosen = attempt ?? { cartId, key: crypto.randomUUID() };
    sessionStorage.setItem(storageKey, JSON.stringify(chosen));
    setAttempt(chosen);
    setPending(true);
    setError(undefined);
    try {
      const result = await checkoutApi.initiate(cartId, chosen.key);
      const saved = { ...chosen, checkoutId: result.checkoutId };
      sessionStorage.setItem(storageKey, JSON.stringify(saved));
      setAttempt(saved);
      setInitiation(result);
      setPollStarted(Date.now());
    } catch (failure) {
      if (failure instanceof ApiError && failure.checkoutId) {
        const saved = { ...chosen, checkoutId: failure.checkoutId };
        sessionStorage.setItem(storageKey, JSON.stringify(saved));
        setAttempt(saved);
        setPollStarted(Date.now());
      }
      setError(failure);
    } finally {
      setPending(false);
    }
  }
  async function restartFailed() {
    setPending(true);
    setError(undefined);
    try {
      const verified = await status.refetch({ throwOnError: true });
      if (verified.data?.status !== 'FAILED' || verified.data.restartAllowed !== true) {
        setError(
          new Error(
            'Checkout recovery is not confirmed. Keep this reference and check its status.',
          ),
        );
        return;
      }
      sessionStorage.removeItem(storageKey);
      setAttempt(null);
      setInitiation(null);
      setConfirmed(false);
    } catch (failure) {
      setError(failure);
    } finally {
      setPending(false);
    }
  }
  const canPay =
    current?.status === 'PAYMENT_PENDING' && payment.data?.status === 'PENDING' && !confirmed;
  return (
    <section className="checkout-page">
      <div className="breadcrumb">
        <Link to="/cart">Your bag</Link>
        <span>/</span>Checkout
      </div>
      <h1>A clear next step.</h1>
      <p className="muted">
        Secure test payment. Prices and fulfillment remain backend-authoritative.
      </p>
      <div className="checkout-layout">
        <div className="checkout-panel">
          <span className="eyebrow">01 / CHECKOUT</span>
          <h2>{current ? 'Your checkout' : 'Verify your bag'}</h2>
          {error !== undefined && <Failure error={error} />}
          {status.error && <Failure error={status.error} />}
          {payment.error && <Failure error={payment.error} />}
          {!current && (
            <>
              <p>
                We’ll check your items, reserve stock and retrieve the exact test payment amount.
              </p>
              <button
                className="button"
                disabled={pending || !stripePromise || !!attempt?.checkoutId}
                onClick={initiate}
              >
                {pending
                  ? 'Preparing…'
                  : attempt
                    ? 'Resume with the same checkout key'
                    : 'Prepare checkout'}
              </button>
              {attempt?.checkoutId && (
                <button
                  className="text-button"
                  disabled={status.isFetching}
                  onClick={() => void status.refetch()}
                >
                  Check existing checkout status
                </button>
              )}
            </>
          )}
          {!stripePromise && (
            <Notice>
              Payment setup is unavailable. Configure a public Stripe <strong>test</strong>{' '}
              publishable key to enable checkout. Live keys are not accepted.
            </Notice>
          )}
          {current && (
            <>
              <div className="status-line">
                <span>Status</span>
                <strong>{current.status.replaceAll('_', ' ')}</strong>
              </div>
              {current.amount && current.currency && (
                <p className="checkout-amount">{money(current.amount, current.currency)}</p>
              )}
              {payment.data?.status === 'FAILED' ? (
                <Notice error>
                  This payment attempt failed. Payment retry is not supported. Contact the operator;
                  do not create a replacement charge.
                </Notice>
              ) : (
                canPay && (
                  <>
                    {initiation && options && stripePromise ? (
                      <Elements stripe={stripePromise} options={options}>
                        <PaymentForm
                          confirmed={() => {
                            setConfirmed(true);
                            setInitiation(null);
                            void status.refetch();
                            void payment.refetch();
                          }}
                        />
                      </Elements>
                    ) : (
                      <button
                        className="button"
                        disabled={pending || !stripePromise}
                        onClick={initiate}
                      >
                        Resume payment setup with the same key
                      </button>
                    )}
                  </>
                )
              )}
              {['CREATED', 'PLANNED', 'INVENTORY_RESERVED', 'ORDER_CREATED'].includes(
                current.status,
              ) && (
                <button className="button" disabled={pending} onClick={initiate}>
                  Resume initialization with the same key
                </button>
              )}
              {confirmed && current.status !== 'COMPLETED' && (
                <Notice>
                  Confirmation submitted. Waiting for verified backend fulfillment; do not pay
                  again.
                </Notice>
              )}
              {current.status === 'FAILED' && status.data?.restartAllowed === true && (
                <>
                  <Notice>
                    Checkout stopped before payment initialization and reservations were released.
                    Review your bag before preparing a new checkout.
                  </Notice>
                  <button
                    className="text-button"
                    disabled={pending || status.isFetching}
                    onClick={restartFailed}
                  >
                    Review and start a new checkout
                  </button>
                </>
              )}
              {current.status === 'COMPLETED' && (
                <Notice>
                  Your purchase is complete. Order and inventory processing succeeded. Email
                  delivery is independent.
                </Notice>
              )}
              {terminal.has(current.status) && current.status !== 'COMPLETED' && (
                <Notice error>
                  This checkout requires attention ({current.status}). No new payment will be
                  started automatically.
                </Notice>
              )}
              <p className="fine-print">Checkout reference: {current.checkoutId}</p>
              <button
                className="text-button"
                disabled={status.isFetching}
                onClick={() => {
                  setPollStarted(Date.now());
                  void status.refetch();
                  void payment.refetch();
                }}
              >
                Refresh status
              </button>
              {current.status === 'COMPLETED' && (
                <button
                  className="text-button"
                  onClick={() => {
                    sessionStorage.removeItem(storageKey);
                    setAttempt(null);
                    setInitiation(null);
                    setConfirmed(false);
                  }}
                >
                  Start a new checkout
                </button>
              )}
            </>
          )}
        </div>
        <aside className="checkout-panel">
          <span className="eyebrow">02 / ORDER SNAPSHOT</span>
          <h2>The details, confirmed.</h2>
          {order.error && <Failure error={order.error} />}
          {order.data ? (
            <>
              <p>Order {order.data.id}</p>
              <strong className="badge">{order.data.status}</strong>
              {order.data.items.map((item) => (
                <div className="order-line" key={item.productId}>
                  <span>
                    {item.productName} × {item.quantity}
                  </span>
                  <span>{money(item.lineTotal, order.data.currency)}</span>
                </div>
              ))}
              <div className="order-line">
                <strong>Total</strong>
                <strong>{money(order.data.totalAmount, order.data.currency)}</strong>
              </div>
            </>
          ) : (
            <p>Your backend-priced order snapshot will appear after checkout is prepared.</p>
          )}
          <p className="fine-print">
            No shipping, taxes, refunds or coordinated cancellation are offered by the current API.
          </p>
        </aside>
      </div>
    </section>
  );
}
