import { decodeJson, encodeJson } from './codec';

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code?: string,
    options?: ErrorOptions,
    public readonly checkoutId?: string,
  ) {
    super(errorMessage(status, code), options);
  }
}

function errorMessage(status: number, code?: string): string {
  const messages: Record<string, string> = {
    AI_CATALOG_UNAVAILABLE:
      'Catalog data is temporarily unavailable. Your conversation is preserved; try later.',
    AI_STALE_CONTEXT:
      'A previously displayed product no longer exists. Ask for new products to continue.',
    AI_UNAVAILABLE:
      'The shopping assistant is unavailable. You can continue browsing the collection.',
    AI_TIMEOUT:
      'The shopping assistant timed out. No purchase was made; continue browsing or try later.',
    AI_INVALID_OUTPUT:
      'The assistant could not safely interpret this request. Try a simpler shopping question.',
    AI_INVALID_INPUT: 'Check your question or reset the conversation before trying again.',
    AI_BUSY: 'The assistant is busy. Wait before sending another message.',
    CATEGORY_IN_USE:
      'This category contains products. Move or remove those products before deleting it.',
    DUPLICATE_CATEGORY_SLUG: 'A category already uses this slug.',
    DUPLICATE_PRODUCT_SKU: 'A product already uses this SKU.',
    DUPLICATE_PRODUCT_SLUG: 'A product already uses this slug.',
    DUPLICATE_EMAIL: 'This email is already registered.',
    INVALID_STOCK_ADJUSTMENT:
      'This adjustment exceeds stock limits or would reduce reserved stock.',
    INVENTORY_ITEM_ALREADY_EXISTS: 'Inventory has already been initialized for this product.',
    CHECKOUT_CONFLICT: 'This checkout cannot be initiated again. Check its existing status.',
  };
  if (code && messages[code]) return messages[code];
  if (status === 401) return 'Please sign in again to continue.';
  if (status === 403) return 'Your account does not have permission for this action.';
  if (status === 404) return 'The requested item could not be found.';
  if (status === 400) return 'Please check the entered values and try again.';
  if (status === 429) return 'Too many requests. Wait before trying again.';
  if (status === 409)
    return 'This action conflicts with the current state. Reload before trying again.';
  return 'The service is unavailable. The outcome may be unknown; check the current state before repeating an action.';
}

let accessToken: string | null = null;
let refreshSession: (() => Promise<boolean>) | null = null;
let sessionVersion = 0;
export function configureSession(token: string | null, refresh: (() => Promise<boolean>) | null) {
  if (token === null) sessionVersion++;
  accessToken = token;
  refreshSession = refresh;
}

export async function request<T>(
  path: string,
  options: RequestInit = {},
  authenticated = true,
): Promise<T> {
  const target = new URL(`/api/v1${path}`, 'https://commercecore.invalid');
  if (
    !path.startsWith('/') ||
    path.startsWith('//') ||
    path.includes('\\') ||
    target.origin !== 'https://commercecore.invalid' ||
    !target.pathname.startsWith('/api/v1/')
  ) {
    throw new ApiError(400);
  }
  const startedInSession = sessionVersion;
  function requireCurrentSession() {
    if (authenticated && startedInSession !== sessionVersion) throw new ApiError(401);
  }
  async function send() {
    const headers = new Headers(options.headers);
    headers.delete('Authorization');
    if (options.body) headers.set('Content-Type', 'application/json');
    if (authenticated && accessToken) headers.set('Authorization', `Bearer ${accessToken}`);
    return fetch(`/api/v1${path}`, {
      ...options,
      headers,
      cache: 'no-store',
      credentials: 'omit',
      redirect: 'error',
    });
  }
  let response: Response;
  try {
    response = await send();
    // Security denials happen before business execution. Other write failures are never retried.
    if (
      response.status === 401 &&
      authenticated &&
      startedInSession === sessionVersion &&
      refreshSession &&
      (await refreshSession()) &&
      startedInSession === sessionVersion
    )
      response = await send();
  } catch {
    throw new ApiError(0);
  }
  requireCurrentSession();
  if (!response.ok) {
    let code: string | undefined;
    let checkoutId: string | undefined;
    try {
      const problem: unknown = await response.json();
      if (
        problem &&
        typeof problem === 'object' &&
        'code' in problem &&
        typeof problem.code === 'string'
      )
        code = problem.code;
      if (
        response.status === 409 &&
        code === 'CHECKOUT_CONFLICT' &&
        problem &&
        typeof problem === 'object' &&
        'checkoutId' in problem &&
        typeof problem.checkoutId === 'string' &&
        /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(problem.checkoutId)
      )
        checkoutId = problem.checkoutId;
    } catch {
      /* An upstream failure need not have a JSON body. */
    }
    throw new ApiError(response.status, code, undefined, checkoutId);
  }
  if (response.status === 204) return undefined as T;
  const body = await response.text();
  requireCurrentSession();
  try {
    return decodeJson(body) as T;
  } catch (cause) {
    throw new ApiError(502, undefined, { cause });
  }
}

export const json = (method: string, body?: unknown): RequestInit => ({
  method,
  ...(body === undefined ? {} : { body: encodeJson(body) }),
});
