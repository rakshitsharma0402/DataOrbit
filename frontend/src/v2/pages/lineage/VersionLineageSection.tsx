import { useEffect, useState } from 'react';

import type { LineageGraphBody } from '../../api/types.ts';
import { ErrorMessage, Skeleton } from '../../components/feedback.tsx';
import { Link } from '../../components/Link.tsx';
import { t } from '../../i18n/messages.ts';
import { useSession } from '../../session/context.ts';
import { LineageGraph } from './LineageGraph.tsx';
import { lineageApi, lineagePath } from './lineageFormat.ts';

/** The version page's lineage section: the direct sources and results, and a link to the full graph. */
export function VersionLineageSection({ workspaceId, assetId, versionNumber }: { workspaceId: string; assetId: string; versionNumber: number }) {
  const { api } = useSession();
  const [graph, setGraph] = useState<LineageGraphBody | null>(null);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    api.get<LineageGraphBody>(`${lineageApi.version(workspaceId, assetId, versionNumber)}?depth=1`)
      .then((body) => {
        setGraph(body);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, workspaceId, assetId, versionNumber]);

  return (
    <section aria-labelledby="version-lineage">
      <h2 id="version-lineage">{t('lineage.heading')}</h2>
      <p>{t('lineage.intro')}</p>
      <p><Link href={lineagePath(workspaceId, assetId, versionNumber)}>{t('lineage.open')}</Link></p>
      {error !== null && <ErrorMessage error={error} />}
      {error === null && (graph === null ? <Skeleton lines={2} /> : <LineageGraph graph={graph} workspaceId={workspaceId} />)}
    </section>
  );
}
