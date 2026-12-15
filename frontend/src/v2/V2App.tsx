import { useEffect, useMemo } from 'react';

import { ApiClient, ApiError } from './api/client.ts';
import type { Session } from './api/types.ts';
import { Button } from './components/Button.tsx';
import { ErrorMessage, Skeleton, ToastProvider } from './components/feedback.tsx';
import { t } from './i18n/messages.ts';
import { LiveProvider } from './live/LiveProvider.tsx';
import { AdminPage } from './pages/AdminPage.tsx';
import { AppFrame, type Section } from './pages/AppFrame.tsx';
import { HomePage } from './pages/HomePage.tsx';
import { LoginPage } from './pages/LoginPage.tsx';
import { AssetPage } from './pages/catalog/AssetPage.tsx';
import { CatalogPage } from './pages/catalog/CatalogPage.tsx';
import { VersionPage } from './pages/catalog/VersionPage.tsx';
import { IngestionListPage } from './pages/ingestion/IngestionListPage.tsx';
import { IngestionRequestPage } from './pages/ingestion/IngestionRequestPage.tsx';
import { NewIngestionPage } from './pages/ingestion/NewIngestionPage.tsx';
import { ReviewQueuePage } from './pages/ingestion/ReviewQueuePage.tsx';
import { MembersPage } from './pages/MembersPage.tsx';
import { AuditPage } from './pages/audit/AuditPage.tsx';
import { DeliveryPage } from './pages/delivery/DeliveryPage.tsx';
import { LineagePage } from './pages/lineage/LineagePage.tsx';
import { NewPipelinePage } from './pages/pipelines/NewPipelinePage.tsx';
import { PipelineListPage } from './pages/pipelines/PipelineListPage.tsx';
import { PipelinePage } from './pages/pipelines/PipelinePage.tsx';
import { RunPage } from './pages/pipelines/RunPage.tsx';
import { loginPath, navigate, type Route, routeOf, useLocation } from './router.ts';
import { useSession } from './session/context.ts';
import { SessionProvider } from './session/session.tsx';
import { useTheme } from './theme/theme.ts';

const LAST_WORKSPACE = 'dataorbit.workspace';

/** The v2 web application: the session, the theme and the page of the current address. */
export function V2App({ api, createSocket }: { api?: ApiClient; createSocket?: (url: string) => WebSocket }) {
  const client = useMemo(() => api ?? new ApiClient(), [api]);
  return (
    <SessionProvider api={client}>
      <ToastProvider>
        <Pages {...(createSocket === undefined ? {} : { createSocket })} />
      </ToastProvider>
    </SessionProvider>
  );
}

function Pages({ createSocket }: { createSocket?: (url: string) => WebSocket }) {
  const { state, refresh, expire } = useSession();
  const { choice, choose } = useTheme();
  const location = useLocation();
  const route = routeOf(location);
  const search = location.includes('?') ? location.slice(location.indexOf('?')) : '';

  useEffect(() => {
    if (state.status === 'signedOut' && route.page !== 'login') {
      navigate(loginPath(location), true);
    }
    if (state.status === 'signedIn' && route.page === 'login') {
      navigate('/', true);
    }
  }, [state.status, route.page, location]);

  if (route.page === 'login') {
    return state.status === 'signedIn' ? null : <LoginPage search={search} />;
  }
  if (state.status !== 'signedIn') {
    return <Skeleton />;
  }

  const session = state.session;
  const workspace = currentWorkspace(session, 'workspaceId' in route ? route.workspaceId : null);
  if (workspace === null) {
    return (
      <main id="main" className="do-frame__main">
        <ErrorMessage error={new ApiError(404, { type: '', title: '', status: 404, code: 'WORKSPACE_NOT_FOUND' })} />
        <Button onClick={() => { navigate('/'); }}>{t('page.backHome')}</Button>
      </main>
    );
  }
  window.localStorage.setItem(`${LAST_WORKSPACE}.${session.account.accountId}`, workspace.workspaceId);

  const section = sectionOf(route.page);
  return (
    <LiveProvider
      key={workspace.workspaceId}
      workspaceId={workspace.workspaceId}
      {...(createSocket === undefined ? {} : { createSocket })}
      onEnded={(code) => {
        if (code === 4401) {
          expire(); // the session ended: sign in again and come back here
        } else {
          void refresh().then(() => { navigate('/', true); }); // access to this workspace was removed
        }
      }}
    >
      <AppFrame workspace={workspace} section={section} theme={choice} onTheme={choose}>
        {route.page === 'home' && <HomePage workspace={workspace} />}
        {route.page === 'members' && <MembersPage workspace={workspace} />}
        {route.page === 'assets' && <CatalogPage workspace={workspace} />}
        {route.page === 'asset' && <AssetPage key={route.assetId} workspace={workspace} assetId={route.assetId} />}
        {route.page === 'version' && (
          <VersionPage key={`${route.assetId}/${String(route.versionNumber)}`} workspace={workspace}
            assetId={route.assetId} versionNumber={route.versionNumber} />
        )}
        {route.page === 'lineage' && (
          <LineagePage key={`${route.assetId}/${String(route.versionNumber)}`} workspace={workspace}
            assetId={route.assetId} versionNumber={route.versionNumber} />
        )}
        {route.page === 'ingestions' && <IngestionListPage workspace={workspace} />}
        {route.page === 'newIngestion' && <NewIngestionPage workspace={workspace} />}
        {route.page === 'ingestion' && (
          <IngestionRequestPage key={route.requestId} workspace={workspace} requestId={route.requestId} />
        )}
        {route.page === 'review' && <ReviewQueuePage workspace={workspace} />}
        {route.page === 'delivery' && <DeliveryPage workspace={workspace} />}
        {route.page === 'audit' && <AuditPage workspace={workspace} />}
        {route.page === 'pipelines' && <PipelineListPage workspace={workspace} />}
        {route.page === 'newPipeline' && <NewPipelinePage workspace={workspace} />}
        {route.page === 'pipeline' && <PipelinePage key={route.pipelineId} workspace={workspace} pipelineId={route.pipelineId} />}
        {route.page === 'run' && (
          <RunPage key={route.runId} workspace={workspace} pipelineId={route.pipelineId} runId={route.runId} />
        )}
        {route.page === 'admin' && (session.account.platformAdmin ? <AdminPage /> : <NotFound />)}
        {route.page === 'notFound' && <NotFound />}
      </AppFrame>
    </LiveProvider>
  );
}

/** The navigation section a page belongs to. */
function sectionOf(page: Route['page']): Section {
  switch (page) {
    case 'members':
    case 'admin':
    case 'review':
    case 'delivery':
    case 'audit':
      return page;
    case 'assets':
    case 'asset':
    case 'version':
    case 'lineage':
      return 'catalog';
    case 'ingestions':
    case 'newIngestion':
    case 'ingestion':
      return 'ingestion';
    case 'pipelines':
    case 'newPipeline':
    case 'pipeline':
    case 'run':
      return 'pipelines';
    default:
      return 'home';
  }
}

/** The workspace in the address, else the last one used, else the default, else the first. */
function currentWorkspace(session: Session, fromRoute: string | null) {
  if (fromRoute !== null) {
    return session.workspaces.find((w) => w.workspaceId === fromRoute) ?? null;
  }
  const last = window.localStorage.getItem(`${LAST_WORKSPACE}.${session.account.accountId}`);
  return (
    session.workspaces.find((w) => w.workspaceId === last) ??
    session.workspaces.find((w) => w.isDefault) ??
    session.workspaces[0] ??
    null
  );
}

function NotFound() {
  return (
    <>
      <h1>{t('page.notFound')}</h1>
      <p>{t('page.notFoundText')}</p>
    </>
  );
}
