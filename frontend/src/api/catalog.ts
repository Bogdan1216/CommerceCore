import { request } from './client';
import type { Category, Page, Product } from './types';

export const products = (page = 0, categoryId = '') =>
  request<Page<Product>>(
    `/products?${new URLSearchParams({ page: String(page), size: '12', ...(categoryId ? { categoryId } : {}) })}`,
    {},
    false,
  );
export const categories = (page = 0) =>
  request<Page<Category>>(`/categories?page=${page}&size=100`, {}, false);
export const product = (id: string) => request<Product>(`/products/${id}`, {}, false);
