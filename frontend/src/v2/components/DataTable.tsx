import type { ReactNode } from 'react';

import { t } from '../i18n/messages.ts';
import { Button } from './Button.tsx';

export interface Column<T> {
  key: string;
  header: string;
  render: (row: T) => ReactNode;
  /** Numbers are right-aligned so they line up (specification 09, principle 7). */
  numeric?: boolean;
  sortable?: boolean;
}

export interface Sort {
  key: string;
  direction: 'ascending' | 'descending';
}

interface Props<T> {
  caption: string;
  columns: readonly Column<T>[];
  rows: readonly T[];
  rowKey: (row: T) => string;
  empty: ReactNode;
  sort?: Sort;
  onSort?: (sort: Sort) => void;
  /** Zero-based page number and total pages, when the list is paged by the server. */
  page?: { number: number; totalPages: number };
  onPage?: (number: number) => void;
}

/** A table with a caption, keyboard-operable sorting and paging. */
export function DataTable<T>({ caption, columns, rows, rowKey, empty, sort, onSort, page, onPage }: Props<T>) {
  if (rows.length === 0) {
    return <div className="do-table__empty">{empty}</div>;
  }
  return (
    <div className="do-table">
      <table>
        <caption>{caption}</caption>
        <thead>
          <tr>
            {columns.map((column) => {
              const sorted = sort?.key === column.key ? sort.direction : undefined;
              return (
                <th key={column.key} scope="col" aria-sort={sorted ?? (column.sortable ? 'none' : undefined)}
                  className={column.numeric ? 'do-table__numeric' : undefined}>
                  {column.sortable && onSort ? (
                    <button
                      type="button"
                      className="do-table__sort"
                      aria-label={t('table.sortBy', { column: column.header })}
                      onClick={() => {
                        onSort({ key: column.key, direction: sorted === 'ascending' ? 'descending' : 'ascending' });
                      }}
                    >
                      {column.header}
                      <span aria-hidden="true">{sorted === 'ascending' ? ' ▲' : sorted === 'descending' ? ' ▼' : ' ↕'}</span>
                    </button>
                  ) : (
                    column.header
                  )}
                </th>
              );
            })}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={rowKey(row)}>
              {columns.map((column) => (
                <td key={column.key} className={column.numeric ? 'do-table__numeric' : undefined}>
                  {column.render(row)}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
      {page !== undefined && onPage !== undefined && page.totalPages > 1 && (
        <nav className="do-table__pager" aria-label={caption}>
          <Button disabled={page.number === 0} onClick={() => { onPage(page.number - 1); }}>
            {t('table.previous')}
          </Button>
          <span>{t('table.pageOf', { page: page.number + 1, pages: page.totalPages })}</span>
          <Button disabled={page.number + 1 >= page.totalPages} onClick={() => { onPage(page.number + 1); }}>
            {t('table.next')}
          </Button>
        </nav>
      )}
    </div>
  );
}
