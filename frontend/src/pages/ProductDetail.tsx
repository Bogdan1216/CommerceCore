import { useEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useParams } from 'react-router-dom';
import { product } from '../api/catalog';
import { money } from '../api/codec';
import { useAuth } from '../auth/AuthProvider';
import { useCart } from '../hooks/useCart';
import { Failure, Field, Notice, ProductArt } from '../components/ui';

export function ProductDetail() {
  const { id = '' } = useParams();
  const query = useQuery({ queryKey: ['product', id], queryFn: () => product(id) });
  const { user } = useAuth();
  const { mutation } = useCart();
  const [quantity, setQuantity] = useState(1);
  const submitted = useRef(false);
  useEffect(() => {
    submitted.current = false;
    mutation.reset();
    setQuantity(1);
  }, [id, mutation.reset]);
  return (
    <>
      <div className="breadcrumb">
        <Link to="/">Shop</Link>
        <span>/</span>Product details
      </div>
      {query.isPending && <Notice>Loading product…</Notice>}
      {query.error && <Failure error={query.error} />}
      {query.data && (
        <section className="product-detail">
          <ProductArt name={query.data.name} />
          <div className="product-info">
            <span className="eyebrow">THE COMMERCECORE COLLECTION</span>
            <h1>{query.data.name}</h1>
            <p className="detail-price">{money(query.data.price, query.data.currency)}</p>
            {query.data.description && <p className="description">{query.data.description}</p>}
            <div className="purchase-area">
              <Field label="Quantity">
                <input
                  aria-label="Quantity"
                  type="number"
                  min={1}
                  max={2147483647}
                  step={1}
                  value={quantity}
                  onChange={(event) => {
                    submitted.current = false;
                    mutation.reset();
                    setQuantity(Number(event.target.value));
                  }}
                />
              </Field>
              {user ? (
                <button
                  className="button full"
                  disabled={
                    mutation.isPending ||
                    mutation.isSuccess ||
                    !Number.isInteger(quantity) ||
                    quantity < 1 ||
                    quantity > 2147483647
                  }
                  onClick={() => {
                    if (submitted.current) return;
                    submitted.current = true;
                    mutation.mutate(
                      { action: 'add', productId: id, quantity },
                      {
                        onError: () => {
                          submitted.current = false;
                        },
                      },
                    );
                  }}
                >
                  {mutation.isPending
                    ? 'Adding…'
                    : mutation.isSuccess
                      ? 'Added to bag'
                      : 'Add to shopping bag'}
                </button>
              ) : (
                <Link className="button full" to="/account" state={{ from: `/products/${id}` }}>
                  Sign in to add to bag
                </Link>
              )}
              {mutation.error && <Failure error={mutation.error} />}
              {mutation.isSuccess && (
                <Notice>
                  Added to your bag. <Link to="/cart">View bag →</Link>
                </Notice>
              )}
              <p className="fine-print">
                Stock is checked at checkout. Adding an item does not reserve it.
              </p>
            </div>
            <dl className="product-facts">
              <dt>SKU</dt>
              <dd>{query.data.sku}</dd>
              <dt>Currency</dt>
              <dd>{query.data.currency}</dd>
            </dl>
          </div>
        </section>
      )}
    </>
  );
}
