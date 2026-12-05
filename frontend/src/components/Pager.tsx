interface PagerProps {
  readonly label: string;
  readonly page: number;
  readonly totalPages: number;
  readonly onPage: (page: number) => void;
}

/** Previous and next buttons for a backend-paged list. */
export function Pager({ label, page, totalPages, onPage }: PagerProps) {
  if (totalPages <= 1) {
    return null;
  }
  return (
    <nav aria-label={`${label} pages`} className="actions">
      <button type="button" disabled={page === 0} onClick={() => { onPage(page - 1); }}>
        Previous
      </button>
      <span>
        Page {page + 1} of {totalPages}
      </span>
      <button type="button" disabled={page + 1 >= totalPages} onClick={() => { onPage(page + 1); }}>
        Next
      </button>
    </nav>
  );
}
