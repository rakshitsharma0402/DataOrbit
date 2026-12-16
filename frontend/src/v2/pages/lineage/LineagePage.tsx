import { useCallback, useEffect, useState } from 'react';

import type { Asset, LineageDirection, LineageGraphBody, Workspace } from '../../api/types.ts';
import { ErrorMessage, Skeleton } from '../../components/feedback.tsx';
import { SelectField } from '../../components/fields.tsx';
import { Link } from '../../components/Link.tsx';
import { t } from '../../i18n/messages.ts';
import { useSession } from '../../session/context.ts';
import { catalogApi, catalogPaths } from '../catalog/catalogFormat.ts';
import { LineageGraph } from './LineageGraph.tsx';
import { lineageApi } from './lineageFormat.ts';

const DIRECTIONS: readonly LineageDirection[] = ['BOTH', 'UPSTREAM', 'DOWNSTREAM'];
const DEPTHS = [1, 2, 3, 5, 10] as const;

/** The lineage page of a version (specification 09, Lineage): upstream and downstream, with a text alternative. */
export function LineagePage({ workspace, assetId, versionNumber }: { workspace: Workspace; assetId: string; versionNumber: number }) {
  const { api } = useSession();
  const [asset, setAsset] = useState<Asset | null>(null);
  const [graph, setGraph] = useState<LineageGraphBody | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [direction, setDirection] = useState<LineageDirection>('BOTH');
  const [depth, setDepth] = useState(5);

  const load = useCallback(() => {
    const query = new URLSearchParams({ direction, depth: String(depth) });
    Promise.all([
      api.get<Asset>(catalogApi.asset(workspace.workspaceId, assetId)),
      api.get<LineageGraphBody>(`${lineageApi.version(workspace.workspaceId, assetId, versionNumber)}?${query.toString()}`),
    ])
      .then(([assetBody, graphBody]) => {
        setAsset(assetBody);
        setGraph(graphBody);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, workspace.workspaceId, assetId, versionNumber, direction, depth]);

  useEffect(load, [load]);

  const back = <Link href={catalogPaths.version(workspace.workspaceId, assetId, versionNumber)}>
    {t('lineage.backToVersion', { number: versionNumber })}
  </Link>;
  if (error !== null) {
    // The link stays first, where the loading view has it, so it is the same element before and after an error.
    return <><p>{back}</p><ErrorMessage error={error} /></>;
  }
  return (
    <>
      <p>{back}</p>
      <h1>{asset === null ? t('lineage.heading') : t('lineage.title', { name: asset.name, number: versionNumber })}</h1>
      <div className="do-filters">
        <SelectField label={t('lineage.direction')} value={direction}
          options={DIRECTIONS.map((value) => ({ value, label: t(`lineage.direction.${value}`) }))}
          onChange={(event) => { setDirection(event.target.value as LineageDirection); }} />
        <SelectField label={t('lineage.depth')} value={String(depth)}
          options={DEPTHS.map((value) => ({ value: String(value), label: String(value) }))}
          onChange={(event) => { setDepth(Number(event.target.value)); }} />
      </div>
      {graph === null ? <Skeleton /> : (
        <>
          {graph.truncated && <p role="status">{t('lineage.truncated')}</p>}
          <LineageGraph graph={graph} workspaceId={workspace.workspaceId} headingLevel={2} />
        </>
      )}
    </>
  );
}
