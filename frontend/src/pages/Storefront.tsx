import { useQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router-dom';
import { categories, products } from '../api/catalog';
import { money } from '../api/codec';
import { Empty, Failure, Notice, Pagination, ProductArt } from '../components/ui';

export function Storefront() {
  const [params, setParams] = useSearchParams();
  const page = Math.max(0, Number(params.get('page')) || 0);
  const categoryId = params.get('categoryId') ?? '';
  const categoryPage = Math.max(0, Number(params.get('categoryPage')) || 0);
  const catalog = useQuery({
    queryKey: ['products', page, categoryId],
    queryFn: () => products(page, categoryId),
  });
  const categoryQuery = useQuery({
    queryKey: ['categories', categoryPage],
    queryFn: () => categories(categoryPage),
  });
  const active = categoryQuery.data?.items.find((category) => category.id === categoryId);
  function choose(id: string) {
    setParams(id ? { categoryId: id } : {});
  }
  return (
    <>
      <div className="breadcrumb">
        Shop <span>/</span> {active?.name ?? (categoryId ? 'Category collection' : 'All products')}
      </div>
      <section className="collection-heading">
        <div>
          <span className="eyebrow">THE CONSIDERED CATALOG</span>
          <h1>
            {active?.name ?? (categoryId ? 'Selected collection' : 'All products')}
            <sup>{catalog.data?.totalElements}</sup>
          </h1>
        </div>
        <p>
          Explore the collection.
          <br />
          Find what belongs in your everyday.
        </p>
      </section>
      <nav className="category-bar" aria-label="Product categories">
        <button className={!categoryId ? 'active' : ''} onClick={() => choose('')}>
          All products
        </button>
        {categoryQuery.data?.items.map((category) => (
          <button
            key={category.id}
            className={category.id === categoryId ? 'active' : ''}
            onClick={() => choose(category.id)}
          >
            {category.name}
          </button>
        ))}
        {categoryPage > 0 && (
          <button
            onClick={() => {
              const next = new URLSearchParams(params);
              next.set('categoryPage', String(categoryPage - 1));
              setParams(next);
            }}
          >
            Previous categories
          </button>
        )}
        {categoryQuery.data && categoryPage + 1 < categoryQuery.data.totalPages && (
          <button
            onClick={() => {
              const next = new URLSearchParams(params);
              next.set('categoryPage', String(categoryPage + 1));
              setParams(next);
            }}
          >
            More categories →
          </button>
        )}
        <span className="category-tail">Name, A–Z</span>
      </nav>
      {categoryQuery.error && <Failure error={categoryQuery.error} />}
      {catalog.isPending && <Notice>Loading the collection…</Notice>}
      {catalog.error && <Failure error={catalog.error} />}
      {catalog.data && (
        <>
          {catalog.data.items.length === 0 ? (
            <Empty title="Room for something new">
              No products are available in this collection.
            </Empty>
          ) : (
            <div className="product-grid">
              {catalog.data.items.map((item) => (
                <Link className="product-card" key={item.id} to={`/products/${item.id}`}>
                  <ProductArt name={item.name} />
                  <div className="product-caption">
                    <h2>{item.name}</h2>
                    <span>{money(item.price, item.currency)}</span>
                  </div>
                  <p className="product-meta">{item.sku}</p>
                </Link>
              ))}
            </div>
          )}
          <Pagination
            page={catalog.data}
            change={(nextPage) => {
              const next = new URLSearchParams(params);
              next.set('page', String(nextPage));
              setParams(next);
            }}
          />
        </>
      )}
    </>
  );
}
