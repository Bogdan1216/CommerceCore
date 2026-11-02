import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { categories, products } from '../api/catalog';
import { catalogManagementApi } from '../api/operations';
import { money } from '../api/codec';
import type { Category, Page, Product, ProductInput } from '../api/types';
import { CategoryPicker } from '../components/CategoryPicker';
import { Empty, Failure, Field, Modal, Notice, Pagination, ProductArt } from '../components/ui';

function CatalogForm({
  item,
  productMode,
  pending,
  save,
}: {
  item?: Category | Product;
  productMode: boolean;
  pending: boolean;
  save: (input: { name: string; slug: string } | ProductInput) => void;
}) {
  const product = item && 'sku' in item ? item : undefined;
  const [categoryId, setCategoryId] = useState(product?.categoryId ?? '');
  const [priceError, setPriceError] = useState('');
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const name = String(form.get('name'));
    const slug = String(form.get('slug'));
    if (!productMode) {
      save({ name, slug });
      return;
    }
    const price = String(form.get('price'));
    if (!/^(0|[1-9]\d{0,14})(\.\d{1,4})?$/.test(price)) {
      setPriceError('Use a nonnegative decimal with at most 15 whole and 4 fractional digits.');
      return;
    }
    setPriceError('');
    const description = String(form.get('description'));
    save({
      categoryId,
      sku: String(form.get('sku')),
      name,
      slug,
      description: description === '' ? null : description,
      price,
      currency: String(form.get('currency')),
    });
  }
  return (
    <form onSubmit={submit} className="catalog-form">
      <fieldset disabled={pending}>
        {productMode && <CategoryPicker value={categoryId} change={setCategoryId} />}
        <Field label="Name">
          <input
            name="name"
            defaultValue={item?.name}
            required
            maxLength={productMode ? 180 : 120}
            pattern=".*\S.*"
          />
        </Field>
        <Field label="Slug" hint="Stored exactly as entered. No automatic rewriting.">
          <input
            name="slug"
            defaultValue={item?.slug}
            required
            maxLength={productMode ? 200 : 140}
            pattern=".*\S.*"
          />
        </Field>
        {productMode && (
          <>
            <Field label="SKU">
              <input
                name="sku"
                defaultValue={product?.sku}
                required
                maxLength={64}
                pattern=".*\S.*"
              />
            </Field>
            <Field label="Description (optional)">
              <textarea name="description" defaultValue={product?.description ?? ''} rows={3} />
            </Field>
            <div className="form-row">
              <Field label="Price" hint="Up to four decimal places; no silent rounding.">
                <input
                  name="price"
                  inputMode="decimal"
                  defaultValue={product?.price ?? ''}
                  required
                />
              </Field>
              <Field label="Currency" hint="Three uppercase ASCII letters.">
                <input
                  name="currency"
                  defaultValue={product?.currency ?? ''}
                  required
                  pattern="[A-Z]{3}"
                  maxLength={3}
                />
              </Field>
            </div>
          </>
        )}
        {priceError && <Notice error>{priceError}</Notice>}
        <button className="button accent full">{pending ? 'Saving…' : 'Save changes'}</button>
      </fieldset>
    </form>
  );
}

export function AdminCatalog({ kind }: { kind: 'products' | 'categories' }) {
  const productMode = kind === 'products';
  const singular = productMode ? 'product' : 'category';
  const [page, setPage] = useState(0);
  const [categoryId, setCategoryId] = useState('');
  const [editing, setEditing] = useState<Category | Product | 'new' | null>(null);
  const [deleting, setDeleting] = useState<Category | Product | null>(null);
  const [success, setSuccess] = useState('');
  const cache = useQueryClient();
  const list = useQuery<Page<Category | Product>>({
    queryKey: [kind, page, categoryId],
    queryFn: async () => (productMode ? products(page, categoryId) : categories(page)),
  });
  const categoryCount = useQuery({ queryKey: ['category-count'], queryFn: () => categories(0) });
  const mutation = useMutation({
    mutationFn: async (input: { name: string; slug: string } | ProductInput | null) => {
      if (input === null && deleting) return catalogManagementApi.remove(kind, deleting.id);
      if (!input) throw new Error('Catalog input is required');
      return catalogManagementApi.save(
        kind,
        editing !== 'new' && editing ? editing.id : null,
        input,
      );
    },
    onSuccess: () => {
      setSuccess(deleting ? `${singular} deleted.` : `${singular} saved.`);
      setEditing(null);
      setDeleting(null);
      void cache.invalidateQueries({ queryKey: [kind] });
      void cache.invalidateQueries({ queryKey: ['product'] });
      void cache.invalidateQueries({ queryKey: ['category-options'] });
      void cache.invalidateQueries({ queryKey: ['category-count'] });
    },
  });
  function close() {
    if (!mutation.isPending) {
      setEditing(null);
      setDeleting(null);
      mutation.reset();
    }
  }
  return (
    <>
      <div className="admin-page-heading">
        <div>
          <span className="eyebrow">CATALOG / {productMode ? 'PRODUCTS' : 'CATEGORIES'}</span>
          <h1>{productMode ? 'Products' : 'Categories'}</h1>
          <p>
            Manage your{' '}
            {productMode ? 'products, prices and catalog' : 'catalog structure and category names'}.
          </p>
        </div>
        <button
          className="button accent"
          onClick={() => {
            mutation.reset();
            setEditing('new');
          }}
        >
          ＋ Add {singular}
        </button>
      </div>
      <div className="metrics">
        <div>
          <span>
            {categoryId
              ? 'Products in selected category'
              : productMode
                ? 'Total products'
                : 'Total categories'}
          </span>
          <strong>{list.data?.totalElements ?? '—'}</strong>
          <small>In your catalog</small>
        </div>
        {productMode && (
          <div>
            <span>Total categories</span>
            <strong>{categoryCount.data?.totalElements ?? '—'}</strong>
            <small>In your catalog</small>
          </div>
        )}
      </div>
      {success && <Notice>{success}</Notice>}
      {list.error && <Failure error={list.error} />}
      {list.isPending && <Notice>Loading {kind}…</Notice>}
      <section className="table-section">
        <div className="table-toolbar">
          <h2>All {kind}</h2>
          {productMode && (
            <CategoryPicker
              value={categoryId}
              change={(value) => {
                setCategoryId(value);
                setPage(0);
              }}
              optional
            />
          )}
          <span className="muted">Name A–Z</span>
        </div>
        {list.data &&
          (list.data.items.length ? (
            <div className="table-scroll">
              <table>
                <thead>
                  <tr>
                    <th>Name</th>
                    <th>{productMode ? 'SKU' : 'Slug'}</th>
                    {productMode && (
                      <>
                        <th>Price</th>
                        <th>Category</th>
                      </>
                    )}
                    <th>
                      <span className="sr-only">Actions</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {list.data.items.map((item) => (
                    <tr key={item.id}>
                      <td>
                        <div className="table-product">
                          {productMode && <ProductArt name={item.name} compact />}
                          <div>
                            <strong>{item.name}</strong>
                            <small>{productMode ? item.slug : item.id}</small>
                          </div>
                        </div>
                      </td>
                      <td>{'sku' in item ? item.sku : item.slug}</td>
                      {'price' in item && (
                        <>
                          <td className="nowrap">{money(item.price, item.currency)}</td>
                          <td>
                            <CategoryName id={item.categoryId} />
                          </td>
                        </>
                      )}
                      <td>
                        <div className="row-actions">
                          <button
                            className="text-button"
                            onClick={() => {
                              mutation.reset();
                              setEditing(item);
                            }}
                          >
                            Edit<span className="sr-only"> {item.name}</span>
                          </button>
                          <button
                            className="text-button danger"
                            onClick={() => {
                              mutation.reset();
                              setDeleting(item);
                            }}
                          >
                            Delete<span className="sr-only"> {item.name}</span>
                          </button>
                          {productMode && (
                            <Link
                              className="text-button"
                              to={`/admin/inventory?productId=${item.id}`}
                            >
                              Stock
                            </Link>
                          )}
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : (
            <Empty title={`No ${kind} here yet`}>Add your first {singular} to begin.</Empty>
          ))}
        {list.data && <Pagination page={list.data} change={setPage} />}
      </section>
      {editing && (
        <Modal title={editing === 'new' ? `Add ${singular}` : `Edit ${singular}`} close={close}>
          {mutation.error && <Failure error={mutation.error} />}
          <CatalogForm
            item={editing === 'new' ? undefined : editing}
            productMode={productMode}
            pending={mutation.isPending}
            save={(input) => mutation.mutate(input)}
          />
        </Modal>
      )}
      {deleting && (
        <Modal title={`Delete ${singular}?`} close={close}>
          <p>
            Delete <strong>{deleting.name}</strong>? This action cannot be undone.
            {!productMode && ' Categories containing products cannot be deleted.'}
          </p>
          {mutation.error && <Failure error={mutation.error} />}
          <div className="actions">
            <button className="button secondary" disabled={mutation.isPending} onClick={close}>
              Keep {singular}
            </button>
            <button
              className="button destructive"
              disabled={mutation.isPending}
              onClick={() => mutation.mutate(null)}
            >
              {mutation.isPending ? 'Deleting…' : 'Delete permanently'}
            </button>
          </div>
        </Modal>
      )}
    </>
  );
}

function CategoryName({ id }: { id: string }) {
  const query = useQuery({
    queryKey: ['category', id],
    queryFn: () => catalogManagementApi.category(id),
  });
  return <span title={id}>{query.data?.name ?? id}</span>;
}
