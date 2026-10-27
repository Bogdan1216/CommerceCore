import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { ApiError } from '../api/client';
import { inventoryApi } from '../api/operations';
import { Failure, Field, Notice } from '../components/ui';

export function AdminInventory() {
  const [params, setParams] = useSearchParams();
  const productId = params.get('productId') ?? '';
  const [input, setInput] = useState(productId);
  const [amount, setAmount] = useState('');
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');
  const cache = useQueryClient();
  const item = useQuery({
    queryKey: ['inventory', productId],
    queryFn: () => inventoryApi.get(productId),
    enabled: !!productId,
    retry: false,
  });
  const missing = item.error instanceof ApiError && item.error.code === 'INVENTORY_ITEM_NOT_FOUND';
  const mutation = useMutation({
    mutationFn: (quantity: number) =>
      missing
        ? inventoryApi.initialize(productId, quantity)
        : inventoryApi.adjust(productId, quantity),
    onSuccess: (result) => {
      cache.setQueryData(['inventory', productId], result);
      setAmount('');
      setSuccess('Inventory updated.');
    },
  });
  function submit(event: FormEvent) {
    event.preventDefault();
    const quantity = Number(amount);
    if (
      !/^-?\d+$/.test(amount) ||
      !Number.isInteger(quantity) ||
      quantity < -2147483648 ||
      quantity > 2147483647 ||
      (missing ? quantity < 0 : quantity === 0)
    ) {
      setError(
        missing
          ? 'Enter a whole number from 0 to 2147483647.'
          : 'Enter a nonzero signed 32-bit whole number.',
      );
      return;
    }
    setError('');
    mutation.mutate(quantity);
  }
  return (
    <>
      <div className="admin-page-heading">
        <div>
          <span className="eyebrow">OPERATIONS / INVENTORY</span>
          <h1>Inventory</h1>
          <p>Real stock. Reservation-aware adjustments.</p>
        </div>
      </div>
      <section className="inventory-lookup">
        <form
          onSubmit={(event) => {
            event.preventDefault();
            setSuccess('');
            mutation.reset();
            setError('');
            setAmount('');
            setParams({ productId: input });
          }}
        >
          <Field
            label="Product UUID"
            hint="Inventory is looked up by Product ID, not InventoryItem ID."
          >
            <input
              value={input}
              required
              pattern="[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"
              onChange={(event) => setInput(event.target.value)}
            />
          </Field>
          <button className="button secondary">Look up inventory</button>
        </form>
      </section>
      {productId && item.isPending && <Notice>Loading stock…</Notice>}
      {item.error && !missing && <Failure error={item.error} />}
      {success && <Notice>{success}</Notice>}
      {missing && (
        <Notice>
          No inventory record exists for this product. Initialize on-hand stock below.
        </Notice>
      )}
      {item.data && (
        <>
          <div className="metrics">
            <div>
              <span>On hand</span>
              <strong>{item.data.onHandQuantity}</strong>
            </div>
            <div>
              <span>Reserved</span>
              <strong>{item.data.reservedQuantity}</strong>
            </div>
            <div>
              <span>Available</span>
              <strong>{item.data.availableQuantity}</strong>
            </div>
          </div>
          <p className="fine-print">
            Last updated {new Date(item.data.updatedAt).toLocaleString()}. Values may change as
            reservations are processed.
          </p>
        </>
      )}
      {(item.data || missing) && (
        <section className="inventory-adjust">
          <h2>{missing ? 'Initialize stock' : 'Adjust on-hand quantity'}</h2>
          <p>
            {missing
              ? 'This creates an Inventory record only; it does not create a Catalog product.'
              : 'Use a positive delta to add stock or a negative delta to reduce it. Reserved stock remains protected by the backend.'}
          </p>
          <form onSubmit={submit}>
            <Field label={missing ? 'Initial on-hand quantity' : 'Adjustment delta'}>
              <input
                inputMode="numeric"
                required
                value={amount}
                onChange={(event) => setAmount(event.target.value)}
              />
            </Field>
            {error && <Notice error>{error}</Notice>}
            {mutation.error && <Failure error={mutation.error} />}
            <button className="button accent" disabled={mutation.isPending}>
              {mutation.isPending
                ? 'Applying…'
                : missing
                  ? 'Initialize inventory'
                  : 'Apply adjustment'}
            </button>
          </form>
          <p className="fine-print">
            Adjustments are not retry-idempotent. If an outcome is unknown, look up current stock
            before acting again.
          </p>
        </section>
      )}
    </>
  );
}
