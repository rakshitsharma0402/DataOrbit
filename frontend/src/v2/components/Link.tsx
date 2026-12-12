import type { AnchorHTMLAttributes } from 'react';

import { navigate } from '../router.ts';

/**
 * An in-application link: a real anchor (so it can be opened in a new tab, copied and read by
 * screen readers as a link) that changes the page without a reload on a plain click.
 */
export function Link({ href, onClick, ...rest }: { href: string } & AnchorHTMLAttributes<HTMLAnchorElement>) {
  return (
    <a
      href={href}
      onClick={(event) => {
        onClick?.(event);
        if (!event.defaultPrevented && !event.metaKey && !event.ctrlKey && !event.shiftKey && event.button === 0) {
          event.preventDefault();
          navigate(href);
        }
      }}
      {...rest}
    />
  );
}
