import { useEffect, useState } from 'react';

import type { PageResponse } from '../types/api.ts';

export type PagedRead<T> =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly page: PageResponse<T> }
  | { readonly kind: 'unavailable' };

/**
 * Loads one page from the backend whenever the page number, `version` or `load` changes; pass a
 * memoized `load`. The request in flight is aborted on change and on unmount.
 */
export function usePagedList<T>(
  load: (page: number, signal: AbortSignal) => Promise<PageResponse<T>>,
  page: number,
  version: string,
): PagedRead<T> {
  const key = `${String(page)}|${version}`;
  const [read, setRead] = useState<{ key: string; value: PagedRead<T> }>({ key, value: { kind: 'loading' } });

  useEffect(() => {
    const controller = new AbortController();
    load(page, controller.signal).then(
      (result) => {
        setRead({ key, value: { kind: 'loaded', page: result } });
      },
      () => {
        if (!controller.signal.aborted) {
          setRead({ key, value: { kind: 'unavailable' } });
        }
      },
    );
    return () => {
      controller.abort();
    };
  }, [key, load, page]);

  return read.key === key ? read.value : { kind: 'loading' };
}
