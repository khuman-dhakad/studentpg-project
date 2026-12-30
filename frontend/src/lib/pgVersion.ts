/**
 * Shared client contract for optimistic-lock version tokens on PG mutations.
 *
 * - Versioned documents use non-negative integer versions ("0", "1", ...).
 * - Legacy documents with null/missing version use the explicit sentinel "legacy".
 * - Omitted client versions are never treated as valid authorization.
 */

export const LEGACY_PG_VERSION = 'legacy' as const;

export type ExpectedPGVersionToken = number | typeof LEGACY_PG_VERSION;

export function toExpectedVersion(version: number | null | undefined): string {
  if (typeof version === 'number' && Number.isInteger(version) && version >= 0) {
    return String(version);
  }
  return LEGACY_PG_VERSION;
}

export function toJsonExpectedVersion(
  version: number | null | undefined
): ExpectedPGVersionToken {
  if (typeof version === 'number' && Number.isInteger(version) && version >= 0) {
    return version;
  }
  return LEGACY_PG_VERSION;
}

export function appendExpectedVersion(
  url: string,
  version: number | null | undefined
): string {
  const separator = url.includes('?') ? '&' : '?';
  return `${url}${separator}expectedVersion=${encodeURIComponent(toExpectedVersion(version))}`;
}
