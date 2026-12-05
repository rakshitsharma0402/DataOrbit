/**
 * Small runtime checks for response bodies. The backend is trusted, but a body that does not match
 * the contract is reported as an ApiError instead of reaching the UI half-typed.
 */

export type Fields = Readonly<Record<string, unknown>>;

export function isObject(value: unknown): value is Fields {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

export function isString(value: unknown): value is string {
  return typeof value === 'string';
}

export function isNumber(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value);
}

export function isNullableString(value: unknown): value is string | null {
  return value === null || isString(value);
}

export function isNullableNumber(value: unknown): value is number | null {
  return value === null || isNumber(value);
}

export function isOneOf<T extends string>(values: readonly T[]) {
  return (value: unknown): value is T => typeof value === 'string' && (values as readonly string[]).includes(value);
}

export function isNullableOneOf<T extends string>(values: readonly T[]) {
  const check = isOneOf(values);
  return (value: unknown): value is T | null => value === null || check(value);
}
