import { describe, expect, it } from 'vitest';
import { decodeJson, encodeJson, money } from '../api/codec';

describe('exact money representation', () => {
  it('preserves the largest supported price and ordinary numeric metadata', () => {
    expect(decodeJson('{"price":999999999999999.9999,"quantity":2,"page":0}')).toEqual({
      price: '999999999999999.9999',
      quantity: 2,
      page: 0,
    });
  });
  it('sends prices as exact JSON numbers rather than quoted strings or binary approximations', () => {
    expect(encodeJson({ name: ' Product ', price: '999999999999999.9999' })).toBe(
      '{"name":" Product ","price":999999999999999.9999}',
    );
  });
  it.each([
    ['999999999999999.9999', 'RON', 'RON 999,999,999,999,999.9999'],
    ['0.0000', 'USD', 'USD 0.00'],
    ['19.9000', 'EUR', 'EUR 19.90'],
  ])('formats %s without silently rounding', (amount, currency, expected) => {
    expect(money(amount, currency)).toBe(expected);
  });
  it('rejects unsupported non-money numbers instead of silently losing precision', () => {
    expect(() => decodeJson('{"quantity":9007199254740993}')).toThrow();
  });
});
