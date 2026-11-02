import { ApiError, request } from './client';
import type { Category, Page, Product } from './types';

export const products = (page = 0, categoryId = '') =>
  request<Page<Product>>(
    `/products?${new URLSearchParams({ page: String(page), size: '12', ...(categoryId ? { categoryId } : {}) })}`,
    {},
    false,
  ).then(checkPage);
export const categories = (page = 0) =>
  request<Page<Category>>(`/categories?page=${page}&size=100`, {}, false).then(checkPage);
export const product = (id: string) => request<Product>(`/products/${id}`, {}, false);

function checkPage<T>(page: Page<T>): Page<T> {
  if (
    !page ||
    !Array.isArray(page.items) ||
    !['page', 'size', 'totalElements', 'totalPages'].every(
      (key) =>
        Number.isSafeInteger(page[key as keyof Page<T>]) && Number(page[key as keyof Page<T>]) >= 0,
    )
  ) {
    throw new ApiError(502);
  }
  return page;
}
