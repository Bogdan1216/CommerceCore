import { useCategories } from '../hooks/useCategories';
import { Failure, Field } from './ui';

export function CategoryPicker({
  value,
  change,
  optional = false,
}: {
  value: string;
  change: (value: string) => void;
  optional?: boolean;
}) {
  const query = useCategories();
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div>
      <Field label="Category">
        <select
          name="categoryId"
          required={!optional}
          value={value}
          onChange={(event) => change(event.target.value)}
        >
          <option value="">{optional ? 'All categories' : 'Select a category'}</option>
          {value && !items.some((item) => item.id === value) && (
            <option value={value}>{value}</option>
          )}
          {items.map((item) => (
            <option value={item.id} key={item.id}>
              {item.name}
            </option>
          ))}
        </select>
      </Field>
      {query.hasNextPage && (
        <button
          className="text-button"
          type="button"
          disabled={query.isFetchingNextPage}
          onClick={() => void query.fetchNextPage()}
        >
          Load more categories
        </button>
      )}
      {query.error && <Failure error={query.error} />}
    </div>
  );
}
