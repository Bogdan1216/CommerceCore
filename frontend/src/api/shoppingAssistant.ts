import { json, request } from './client';

export interface ShoppingContext {
  language: 'en' | 'ro';
  filters: {
    terms: string[][];
    exclusions: string[];
    minPrice: string | null;
    maxPrice: string | null;
    currency: string | null;
  };
  productIds: string[];
  turns: number;
}

export interface DiscoveryProduct {
  id: string;
  categoryId: string;
  categoryName: string;
  sku: string;
  name: string;
  slug: string;
  description: string | null;
  price: string;
  currency: string;
}

export interface ShoppingReply {
  status: 'RESULTS' | 'CLARIFICATION' | 'COMPARISON' | 'DETAILS' | 'NO_MATCHES';
  reply: string;
  clarification: string | null;
  products: DiscoveryProduct[];
  comparison: { sameCurrency: boolean; cheaperProductId: string | null; samePrice: boolean } | null;
  context: ShoppingContext;
}

export function askShoppingAssistant(
  message: string,
  context: ShoppingContext | null,
  signal: AbortSignal,
) {
  return request<ShoppingReply>('/catalog-assistant/messages', {
    ...json('POST', { message, context }),
    signal,
  });
}
