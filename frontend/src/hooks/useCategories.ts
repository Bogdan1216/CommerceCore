import { useInfiniteQuery } from '@tanstack/react-query';
import { categories } from '../api/catalog';

export function useCategories() {
  return useInfiniteQuery({
    queryKey: ['category-options'],
    queryFn: ({ pageParam }) => categories(pageParam),
    initialPageParam: 0,
    getNextPageParam: (last) => (last.page + 1 < last.totalPages ? last.page + 1 : undefined),
  });
}
