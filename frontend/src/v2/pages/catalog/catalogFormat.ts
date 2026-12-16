import type { FormatId, StorageTier, VersionState } from '../../api/types.ts';
import type { Tone } from '../../components/toast.ts';
import { isMessageKey, t } from '../../i18n/messages.ts';

const BYTE_UNITS = ['B', 'kB', 'MB', 'GB', 'TB'] as const;

/** Decimal byte sizes (1 MB = 1,000,000 bytes), as the classification policy counts them. */
export function formatBytes(bytes: number): string {
  let value = bytes;
  let unit = 0;
  while (value >= 1000 && unit < BYTE_UNITS.length - 1) {
    value /= 1000;
    unit += 1;
  }
  const digits = unit === 0 || value >= 100 ? 0 : 1;
  return `${value.toLocaleString(undefined, { maximumFractionDigits: digits })} ${BYTE_UNITS[unit] ?? 'B'}`;
}

/** A date and time in the reader's locale and time zone. */
export function formatDate(iso: string): string {
  return new Date(iso).toLocaleString();
}

/** The label of a format, or the format ID itself when it has none. */
export function formatLabel(formatId: string): string {
  const key = `format.${formatId}`;
  return isMessageKey(key) ? t(key) : formatId;
}

export function versionTone(state: VersionState): Tone {
  return state === 'AVAILABLE' ? 'success' : state === 'DELETED' ? 'warning' : 'neutral';
}

export function tierLabel(tier: StorageTier): string {
  return t(`tier.${tier}`);
}

/** Splits a comma-separated tag input into trimmed, lower-case tags without duplicates. */
export function parseTags(text: string): string[] {
  return [...new Set(text.split(',').map((tag) => tag.trim().toLowerCase()).filter((tag) => tag !== ''))];
}

/** The catalog paths of a workspace. */
export const catalogPaths = {
  list: (workspaceId: string) => `/workspaces/${workspaceId}/assets`,
  asset: (workspaceId: string, assetId: string) => `/workspaces/${workspaceId}/assets/${assetId}`,
  version: (workspaceId: string, assetId: string, versionNumber: number) =>
    `/workspaces/${workspaceId}/assets/${assetId}/versions/${String(versionNumber)}`,
};

/** The /api/v2 paths of the catalog. */
export const catalogApi = {
  assets: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/assets`,
  asset: (workspaceId: string, assetId: string) => `/api/v2/workspaces/${workspaceId}/assets/${assetId}`,
  versions: (workspaceId: string, assetId: string) => `/api/v2/workspaces/${workspaceId}/assets/${assetId}/versions`,
  version: (workspaceId: string, assetId: string, versionNumber: number) =>
    `/api/v2/workspaces/${workspaceId}/assets/${assetId}/versions/${String(versionNumber)}`,
  tags: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/asset-tags`,
  members: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/members`,
};

const EXTENSIONS: Readonly<Record<string, FormatId>> = {
  csv: 'csv',
  tsv: 'csv',
  json: 'json',
  jsonl: 'jsonl',
  ndjson: 'jsonl',
  parquet: 'parquet',
};

/** The format suggested by a file name's extension (CSV when unknown). */
export function formatOf(fileName: string): FormatId {
  const extension = fileName.includes('.') ? fileName.slice(fileName.lastIndexOf('.') + 1).toLowerCase() : '';
  return EXTENSIONS[extension] ?? 'csv';
}

/** The readable name of a CSV delimiter as stored in format options (`,`, `;`, `|` or `tab`). */
export function delimiterLabel(value: string): string {
  switch (value) {
    case ';':
      return t('upload.delimiterSemicolon');
    case '|':
      return t('upload.delimiterPipe');
    case 'tab':
      return t('upload.delimiterTab');
    default:
      return t('upload.delimiterComma');
  }
}

/** One stored format option as text: CSV delimiter and comment lines by name, anything else as given. */
export function formatOptionText(key: string, value: string): string {
  if (key === 'delimiter') {
    return `${t('upload.delimiter')}: ${delimiterLabel(value)}`;
  }
  if (key === 'comments') {
    return `${t('upload.comments')}: ${value === 'hash' ? t('upload.commentsHash') : t('upload.commentsNone')}`;
  }
  return `${key}: ${value}`;
}
