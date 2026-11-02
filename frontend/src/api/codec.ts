import { isLosslessNumber, LosslessNumber, parse, stringify } from 'lossless-json';

const decimalFields = new Set([
  'price',
  'amount',
  'totalAmount',
  'unitPrice',
  'lineTotal',
  'minPrice',
  'maxPrice',
]);

export function decodeJson(text: string): unknown {
  return parse(text, (key, value: unknown) => {
    if (!isLosslessNumber(value)) return value;
    if (decimalFields.has(key)) return value.value;
    const number = Number(value.value);
    if (!Number.isSafeInteger(number)) throw new Error('Unsupported numeric response');
    return number;
  });
}

export function encodeJson(value: unknown): string {
  return (
    stringify(value, (key, field: unknown) => {
      if (decimalFields.has(key) && typeof field === 'string') return new LosslessNumber(field);
      return field;
    }) ?? 'null'
  );
}

export function money(amount: string, currency: string): string {
  // Keep all significant digits; never round a catalog amount in binary arithmetic.
  const [whole = '0', fraction = ''] = amount.split('.');
  const grouped = whole.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
  const decimals = fraction.replace(/0+$/, '').padEnd(2, '0');
  return `${currency} ${grouped}.${decimals}`;
}
