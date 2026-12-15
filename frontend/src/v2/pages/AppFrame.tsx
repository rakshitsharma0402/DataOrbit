import { type ReactNode, useEffect, useId, useRef, useState } from 'react';

import type { Workspace } from '../api/types.ts';
import { LiveIndicator } from '../components/feedback.tsx';
import { SelectField } from '../components/fields.tsx';
import { t } from '../i18n/messages.ts';
import { useLiveStatus } from '../live/context.ts';
import { navigate } from '../router.ts';
import { useSession, useSignedIn } from '../session/context.ts';
import type { ThemeChoice } from '../theme/theme.ts';

export type Section = 'home' | 'catalog' | 'ingestion' | 'pipelines' | 'delivery' | 'review' | 'audit' | 'members' | 'admin';

/**
 * The application frame (specification 09): skip link, navigation, workspace switcher with only
 * the account's workspaces, theme switch, live-update indicator and account menu.
 */
export function AppFrame({
  workspace,
  section,
  theme,
  onTheme,
  children,
}: {
  workspace: Workspace;
  section: Section;
  theme: ThemeChoice;
  onTheme: (choice: ThemeChoice) => void;
  children: ReactNode;
}) {
  const session = useSignedIn();
  const live = useLiveStatus();
  const base = `/workspaces/${workspace.workspaceId}`;
  const links: { section: Section; href: string; label: string }[] = [
    { section: 'home', href: base, label: t('nav.home') },
    { section: 'catalog', href: `${base}/assets`, label: t('nav.catalog') },
    { section: 'ingestion', href: `${base}/ingestion`, label: t('nav.ingestion') },
    { section: 'pipelines', href: `${base}/pipelines`, label: t('nav.pipelines') },
    { section: 'delivery', href: `${base}/delivery`, label: t('nav.delivery') },
    { section: 'members', href: `${base}/members`, label: t('nav.members') },
  ];
  if (workspace.role === 'ADMINISTRATOR') {
    links.splice(5, 0, { section: 'review', href: `${base}/review`, label: t('nav.review') },
      { section: 'audit', href: `${base}/audit`, label: t('nav.audit') });
  }
  if (session.account.platformAdmin) {
    links.push({ section: 'admin', href: '/admin', label: t('nav.admin') });
  }

  return (
    <div className="do-frame">
      <a className="do-skip" href="#main">
        {t('app.skipToContent')}
      </a>
      <header className="do-frame__header">
        <span className="do-frame__brand">{t('app.name')}</span>
        <SelectField
          label={t('workspace.switcher')}
          className="do-input do-input--compact"
          value={workspace.workspaceId}
          options={session.workspaces.map((w) => ({ value: w.workspaceId, label: w.name }))}
          onChange={(event) => {
            navigate(`/workspaces/${event.target.value}`);
          }}
        />
        <LiveIndicator status={live} />
        <SelectField
          label={t('theme.label')}
          className="do-input do-input--compact"
          value={theme}
          options={[
            { value: 'system', label: t('theme.system') },
            { value: 'light', label: t('theme.light') },
            { value: 'dark', label: t('theme.dark') },
          ]}
          onChange={(event) => {
            onTheme(event.target.value as ThemeChoice);
          }}
        />
        <AccountMenu name={session.account.displayName} />
      </header>
      <nav className="do-frame__nav" aria-label={t('nav.label')}>
        <ul>
          {links.map((link) => (
            <li key={link.section}>
              <a
                href={link.href}
                aria-current={link.section === section ? 'page' : undefined}
                onClick={(event) => {
                  if (!event.metaKey && !event.ctrlKey && !event.shiftKey && event.button === 0) {
                    event.preventDefault();
                    navigate(link.href);
                  }
                }}
              >
                {link.label}
              </a>
            </li>
          ))}
          <li>
            <a href="/v1">{t('nav.v1')}</a>
          </li>
        </ul>
      </nav>
      <main id="main" className="do-frame__main" tabIndex={-1}>
        {children}
      </main>
    </div>
  );
}

/** A disclosure with the account's actions; Escape closes it and returns focus to its button. */
function AccountMenu({ name }: { name: string }) {
  const { signOut } = useSession();
  const [open, setOpen] = useState(false);
  const menuId = useId();
  const button = useRef<HTMLButtonElement>(null);
  const container = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) {
      return undefined;
    }
    const outside = (event: MouseEvent) => {
      if (container.current !== null && !container.current.contains(event.target as Node)) {
        setOpen(false);
      }
    };
    document.addEventListener('mousedown', outside);
    return () => {
      document.removeEventListener('mousedown', outside);
    };
  }, [open]);

  return (
    <div
      ref={container}
      className="do-menu"
      onKeyDown={(event) => {
        if (event.key === 'Escape' && open) {
          setOpen(false);
          button.current?.focus();
        }
      }}
    >
      <button
        ref={button}
        type="button"
        className="do-button do-button--ghost"
        aria-expanded={open}
        aria-controls={menuId}
        aria-label={t('account.menu', { name })}
        onClick={() => {
          setOpen((value) => !value);
        }}
      >
        {name} <span aria-hidden="true">▾</span>
      </button>
      <div id={menuId} className="do-menu__panel" hidden={!open}>
        <p className="do-menu__caption">{t('account.signedInAs', { name })}</p>
        <button type="button" className="do-button do-button--secondary" onClick={() => void signOut()}>
          {t('account.signOut')}
        </button>
      </div>
    </div>
  );
}
