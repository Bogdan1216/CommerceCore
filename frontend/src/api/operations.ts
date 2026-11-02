import { json, request } from './client';
import type {
  Cart,
  Category,
  Checkout,
  CheckoutInitiation,
  Inventory,
  Order,
  Payment,
  Product,
  ProductInput,
  Tokens,
  User,
} from './types';

export const identityApi = {
  register: (email: string, password: string) =>
    request<User>('/auth/register', json('POST', { email, password }), false),
  login: (email: string, password: string) =>
    request<Tokens>('/auth/login', json('POST', { email, password }), false),
  refresh: (refreshToken: string) =>
    request<Tokens>('/auth/refresh', json('POST', { refreshToken }), false),
  logout: (refreshToken: string) =>
    request<void>('/auth/logout', json('POST', { refreshToken }), false),
  me: () => request<User>('/auth/me'),
};
export const cartApi = {
  create: () => request<Cart>('/carts', json('POST')),
  get: (id: string) => request<Cart>(`/carts/${id}`),
  add: (id: string, productId: string, quantity: number) =>
    request<Cart>(`/carts/${id}/items`, json('POST', { productId, quantity })),
  set: (id: string, productId: string, quantity: number) =>
    request<Cart>(`/carts/${id}/items/${productId}`, json('PUT', { quantity })),
  remove: (id: string, productId: string) =>
    request<void>(`/carts/${id}/items/${productId}`, json('DELETE')),
};
export const checkoutApi = {
  initiate: (cartId: string, key: string) =>
    request<CheckoutInitiation>('/checkouts', {
      ...json('POST', { cartId }),
      headers: { 'Idempotency-Key': key },
    }),
  get: (id: string) => request<Checkout>(`/checkouts/${id}`),
  payment: (id: string) => request<Payment>(`/payments/${id}`),
  order: (id: string) => request<Order>(`/orders/${id}`),
};
export const catalogManagementApi = {
  save: (
    kind: 'products' | 'categories',
    id: string | null,
    input: Pick<Category, 'name' | 'slug'> | ProductInput,
  ) =>
    request<Category | Product>(`/${kind}${id ? `/${id}` : ''}`, json(id ? 'PUT' : 'POST', input)),
  remove: (kind: 'products' | 'categories', id: string) =>
    request<void>(`/${kind}/${id}`, json('DELETE')),
  category: (id: string) => request<Category>(`/categories/${id}`, {}, false),
};
export const inventoryApi = {
  get: (productId: string) => request<Inventory>(`/inventory-items/${productId}`),
  initialize: (productId: string, initialOnHandQuantity: number) =>
    request<Inventory>('/inventory-items', json('POST', { productId, initialOnHandQuantity })),
  adjust: (productId: string, delta: number) =>
    request<Inventory>(`/inventory-items/${productId}/adjustments`, json('POST', { delta })),
};
