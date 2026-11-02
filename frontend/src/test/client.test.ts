import { describe, expect, it, vi } from 'vitest';
import { ApiError, configureSession, json, request } from '../api/client';

describe('Gateway HTTP boundary', () => {
  it('explains throttling without exposing response details or repeating a write', async () => {
    const fetcher = vi.fn().mockResolvedValue(
      new Response('{"code":"REQUEST_RATE_LIMITED","detail":"private details"}', {
        status: 429,
        headers: { 'Retry-After': '60' },
      }),
    );
    vi.stubGlobal('fetch', fetcher);
    await expect(request('/auth/login', json('POST', {}), false)).rejects.toThrow(
      'Too many requests. Wait before trying again.',
    );
    expect(fetcher).toHaveBeenCalledTimes(1);
  });
  it('does not replay an old request under a newly signed-in account', async () => {
    const refresh = vi.fn(async () => true);
    const fetcher = vi.fn(async () => {
      configureSession(null, null);
      configureSession('different-account', refresh);
      return new Response('', { status: 401 });
    });
    vi.stubGlobal('fetch', fetcher);
    configureSession('original-account', refresh);
    await expect(
      request('/categories', json('POST', { name: 'Original intent' })),
    ).rejects.toMatchObject({ status: 401 });
    expect(refresh).not.toHaveBeenCalled();
    expect(fetcher).toHaveBeenCalledTimes(1);
  });
  it('uses same-origin versioned paths and sends no ambient cookies', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response('{"id":"sample"}'));
    vi.stubGlobal('fetch', fetcher);
    configureSession('test-token', null);
    await request('/products', json('POST', { price: '1.0001' }));
    const [path, options] = fetcher.mock.calls[0]!;
    expect(path).toBe('/api/v1/products');
    expect(options.credentials).toBe('omit');
    expect(options.headers.get('Authorization')).toBe('Bearer test-token');
    expect(options.body).toBe('{"price":1.0001}');
  });
  it('never attaches customer tokens to public catalog reads', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response('{}'));
    vi.stubGlobal('fetch', fetcher);
    configureSession('test-token', null);
    await request('/products', {}, false);
    expect(fetcher.mock.calls[0]![1].headers.has('Authorization')).toBe(false);
  });
  it('maps stable CATEGORY_IN_USE without exposing arbitrary response details', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValue(
          new Response('{"code":"CATEGORY_IN_USE","detail":"private SQL"}', { status: 409 }),
        ),
    );
    await expect(request('/categories/id', json('DELETE'))).rejects.toMatchObject({
      status: 409,
      code: 'CATEGORY_IN_USE',
    });
    await expect(request('/categories/id', json('DELETE'))).rejects.not.toThrow('private SQL');
  });
  it('does not automatically repeat a write after a server failure', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response('', { status: 503 }));
    vi.stubGlobal('fetch', fetcher);
    await expect(
      request('/inventory-items/id/adjustments', json('POST', { delta: 1 })),
    ).rejects.toBeInstanceOf(ApiError);
    expect(fetcher).toHaveBeenCalledTimes(1);
  });
  it('refreshes only after an authentication denial and retries using the new token', async () => {
    const fetcher = vi
      .fn()
      .mockResolvedValueOnce(new Response('', { status: 401 }))
      .mockResolvedValueOnce(new Response('{}'));
    vi.stubGlobal('fetch', fetcher);
    const refresh = vi.fn(async () => {
      configureSession('replacement', null);
      return true;
    });
    configureSession('expired', refresh);
    await request('/auth/me');
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(fetcher.mock.calls[1]![1].headers.get('Authorization')).toBe('Bearer replacement');
  });
  it('handles empty success responses', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })));
    await expect(request('/auth/logout', json('POST'))).resolves.toBeUndefined();
  });
});
