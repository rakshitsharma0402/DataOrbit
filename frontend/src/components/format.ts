/** Formats a byte count in exact decimal units (1 MB = 1,000,000 bytes), as the backend classifies. */
export function formatBytes(bytes: number): string {
  if (bytes < 1_000) {
    return `${String(bytes)} B`;
  }
  const units = ['kB', 'MB', 'GB'] as const;
  let value = bytes;
  let unit = 'B';
  for (const next of units) {
    if (value < 1_000) {
      break;
    }
    value /= 1_000;
    unit = next;
  }
  return `${value.toFixed(value < 10 ? 2 : 1)} ${unit}`;
}

/** A whole-number percentage of bytes sent, never above 100. */
export function percent(sent: number, total: number): number {
  if (total <= 0) {
    return 0;
  }
  return Math.min(100, Math.floor((sent / total) * 100));
}

/** An ISO instant as local date and time. */
export function formatInstant(iso: string | null): string {
  if (iso === null) {
    return '—';
  }
  const date = new Date(iso);
  return Number.isNaN(date.getTime()) ? iso : date.toLocaleString();
}
