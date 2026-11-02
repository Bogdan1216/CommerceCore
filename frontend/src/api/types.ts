export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}
export interface Category {
  id: string;
  name: string;
  slug: string;
  createdAt: string;
  updatedAt: string;
}
// Decimal values are strings in UI state; the wire codec preserves JSON numbers.
export interface Product {
  id: string;
  name: string;
  slug: string;
  createdAt: string;
  updatedAt: string;
  categoryId: string;
  sku: string;
  description: string | null;
  price: string;
  currency: string;
}
export interface ProductInput {
  categoryId: string;
  sku: string;
  name: string;
  slug: string;
  description: string | null;
  price: string;
  currency: string;
}
export interface User {
  id: string;
  email: string;
  roles: ('USER' | 'ADMIN')[];
  createdAt: string;
}
export interface Tokens {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
}
export interface Cart {
  id: string;
  items: { productId: string; quantity: number }[];
  createdAt: string;
  updatedAt: string;
}
export type CheckoutStatus =
  | 'CREATED'
  | 'PLANNED'
  | 'INVENTORY_RESERVED'
  | 'ORDER_CREATED'
  | 'PAYMENT_PENDING'
  | 'PAYMENT_CONFIRMED'
  | 'INVENTORY_COMMITTED'
  | 'ORDER_PAID'
  | 'COMPLETED'
  | 'FAILED'
  | 'COMPENSATION_REQUIRED'
  | 'FULFILLMENT_REQUIRED';
export interface Checkout {
  restartAllowed?: boolean;
  checkoutId: string;
  cartId: string;
  orderId: string | null;
  paymentAttemptId: string | null;
  amount: string | null;
  currency: string | null;
  status: CheckoutStatus;
}
export interface CheckoutInitiation extends Checkout {
  clientSecret: string;
}
export interface Payment {
  id: string;
  status: 'PENDING' | 'SUCCEEDED' | 'FAILED';
}
export interface Order {
  id: string;
  status: 'CREATED' | 'CANCELLED' | 'PAID';
  totalAmount: string;
  currency: string;
  items: {
    productId: string;
    productName: string;
    unitPrice: string;
    quantity: number;
    lineTotal: string;
  }[];
}
export interface Inventory {
  id: string;
  productId: string;
  onHandQuantity: number;
  reservedQuantity: number;
  availableQuantity: number;
  updatedAt: string;
}
