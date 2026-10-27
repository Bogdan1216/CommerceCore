import { useQueries } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { product } from '../api/catalog';
import { money } from '../api/codec';
import { useCart } from '../hooks/useCart';
import { Empty, Failure, Notice, ProductArt } from '../components/ui';

export function CartPage() {
  const cart = useCart();
  const details = useQueries({
    queries: (cart.data?.items ?? []).map((item) => ({
      queryKey: ['product', item.productId],
      queryFn: () => product(item.productId),
      retry: false,
    })),
  });
  return (
    <>
      <div className="breadcrumb">
        <Link to="/">Shop</Link>
        <span>/</span>Your bag
      </div>
      <div className="page-heading">
        <h1>
          Shopping bag<sup>{cart.data?.items.length}</sup>
        </h1>
        <Link to="/">Continue exploring ↗</Link>
      </div>
      {cart.isPending && <Notice>Loading your bag…</Notice>}
      {cart.error && <Failure error={cart.error} />}
      {cart.mutation.error && <Failure error={cart.mutation.error} />}
      {!cart.isPending && !cart.error && (!cart.data || cart.data.items.length === 0) && (
        <Empty title="A little room for discovery">
          <Link to="/">Explore the collection →</Link>
        </Empty>
      )}
      {!!cart.data?.items.length && (
        <div className="cart-layout">
          <div>
            {cart.data.items.map((item, index) => {
              const detail = details[index];
              return (
                <article className="cart-line" key={item.productId}>
                  <ProductArt name={detail?.data?.name ?? 'Product'} compact />
                  <div>
                    <Link className="cart-name" to={`/products/${item.productId}`}>
                      {detail?.data?.name ??
                        (detail?.isPending ? 'Loading product…' : 'Product unavailable')}
                    </Link>
                    <p className="muted">
                      {detail?.data
                        ? money(detail.data.price, detail.data.currency)
                        : item.productId}
                    </p>
                    {detail?.error && (
                      <p className="fine-print">
                        Catalog data is unavailable. You can remove this reference.
                      </p>
                    )}
                    <label className="quantity">
                      Quantity
                      <input
                        aria-label={`Quantity for ${detail?.data?.name ?? item.productId}`}
                        type="number"
                        min={1}
                        max={2147483647}
                        step={1}
                        value={item.quantity}
                        disabled={cart.mutation.isPending}
                        onChange={(event) => {
                          const quantity = Number(event.target.value);
                          if (Number.isInteger(quantity) && quantity > 0 && quantity <= 2147483647)
                            cart.mutation.mutate({
                              action: 'set',
                              productId: item.productId,
                              quantity,
                            });
                        }}
                      />
                    </label>
                  </div>
                  <button
                    className="text-button"
                    disabled={cart.mutation.isPending}
                    onClick={() =>
                      cart.mutation.mutate({ action: 'remove', productId: item.productId })
                    }
                  >
                    Remove
                  </button>
                </article>
              );
            })}
          </div>
          <aside className="cart-summary">
            <span className="eyebrow">NEXT, THE DETAILS</span>
            <h2>Ready when you are.</h2>
            <p>Final prices, currency and stock are verified by CommerceCore at checkout.</p>
            <p>No estimated total is presented as a charge.</p>
            <Link
              className={`button full ${cart.mutation.isPending ? 'disabled-link' : ''}`}
              aria-disabled={cart.mutation.isPending}
              to="/checkout"
            >
              Continue to checkout →
            </Link>
            <small>Stripe test mode · No shipping or tax calculation</small>
          </aside>
        </div>
      )}
    </>
  );
}
