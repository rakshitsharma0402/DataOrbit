import { useId } from 'react';

import type { LineageEdge, LineageGraphBody } from '../../api/types.ts';
import { Link } from '../../components/Link.tsx';
import { t } from '../../i18n/messages.ts';
import { navigate } from '../../router.ts';
import { catalogPaths } from '../catalog/catalogFormat.ts';
import { BOX_HEIGHT, BOX_WIDTH, COLUMN_GAP, layoutLineage, MARGIN, ROW_GAP, type LineageBox } from './lineageLayout.ts';

const LABEL_LENGTH = 19;

function short(text: string): string {
  return text.length > LABEL_LENGTH ? `${text.slice(0, LABEL_LENGTH - 1)}…` : text;
}

const x = (column: number) => MARGIN + column * (BOX_WIDTH + COLUMN_GAP);
const y = (row: number) => MARGIN + row * (BOX_HEIGHT + ROW_GAP);

function detail(box: LineageBox): string {
  if (box.node === null) {
    return t('lineage.external');
  }
  return box.node.state === 'AVAILABLE' ? box.node.formatId : t(`versionState.${box.node.state}`);
}

/**
 * The lineage of a version as recorded by its operations (book 5.14): SVG for sighted users, in
 * which every version is a link reachable with the Tab key, and the same graph as a text list, so
 * nothing is only in the picture (specification 09, principle 4). Deleted and purged versions stay
 * on the graph, drawn dashed and named as such.
 */
export function LineageGraph({ graph, workspaceId, headingLevel = 3 }: {
  graph: LineageGraphBody;
  workspaceId: string;
  /** The level of the text alternative's heading, one below the page section's. */
  headingLevel?: 2 | 3;
}) {
  const Heading = headingLevel === 2 ? 'h2' : 'h3';
  const id = useId();
  const { boxes, lines, columns, rows } = layoutLineage(graph);
  const where = new Map(boxes.map((box) => [box.key, box]));
  const width = MARGIN * 2 + columns * BOX_WIDTH + (columns - 1) * COLUMN_GAP;
  const height = MARGIN * 2 + rows * BOX_HEIGHT + (rows - 1) * ROW_GAP;
  const nodes = new Map(graph.nodes.map((node) => [node.versionId, node]));
  const hrefOf = (versionId: string) => {
    const node = nodes.get(versionId);
    return node === undefined ? null : catalogPaths.version(workspaceId, node.assetId, node.versionNumber);
  };
  const name = (versionId: string) => {
    const node = nodes.get(versionId);
    return node === undefined
      ? t('lineage.unknownVersion')
      : t('lineage.versionName', { name: node.assetName, number: node.versionNumber,
        state: t(`versionState.${node.state}`) });
  };
  const versionLink = (versionId: string) => {
    const href = hrefOf(versionId);
    return href === null ? name(versionId) : <Link href={href}>{name(versionId)}</Link>;
  };
  const how = (edge: LineageEdge) => edge.relation === 'INGESTED_FROM'
    ? t('lineage.ingestedFrom', { source: edge.sourceLabel ?? '' })
    : t('lineage.derivedBy', { node: edge.nodeId ?? '' });

  return (
    <div className="do-graph">
      <div className="do-graph__canvas" role="region" aria-labelledby={`${id}-title`}>
        <svg width={width} height={height} viewBox={`0 0 ${String(width)} ${String(height)}`}
          aria-labelledby={`${id}-title`} aria-describedby={`${id}-text`}>
          <title id={`${id}-title`}>{t('lineage.graphTitle')}</title>
          <defs>
            <marker id={`${id}-arrow`} viewBox="0 0 10 10" refX="10" refY="5" markerWidth="7" markerHeight="7"
              orient="auto-start-reverse">
              <path d="M 0 0 L 10 5 L 0 10 z" className="do-graph__arrow" />
            </marker>
          </defs>
          {lines.map((line) => {
            const from = where.get(line.from);
            const to = where.get(line.to);
            if (from === undefined || to === undefined) {
              return null;
            }
            const x1 = x(from.column) + BOX_WIDTH;
            const y1 = y(from.row) + BOX_HEIGHT / 2;
            const x2 = x(to.column);
            const y2 = y(to.row) + BOX_HEIGHT / 2;
            const bend = (x2 - x1) / 2;
            return (
              <path key={line.key} aria-hidden="true"
                d={`M ${String(x1)} ${String(y1)} C ${String(x1 + bend)} ${String(y1)}, ${String(x2 - bend)} ${String(y2)}, ${String(x2)} ${String(y2)}`}
                className={line.edge.relation === 'INGESTED_FROM' ? 'do-graph__edge do-graph__edge--order' : 'do-graph__edge'}
                markerEnd={`url(#${id}-arrow)`} />
            );
          })}
          {boxes.map((box) => {
            const gone = box.node !== null && box.node.state !== 'AVAILABLE';
            const shape = (
              <g className={[
                'do-graph__box',
                box.kind === 'external' ? 'do-graph__box--input' : '',
                box.root ? 'do-graph__box--root' : '',
                gone ? 'do-graph__box--gone' : '',
              ].filter((c) => c !== '').join(' ')}>
                <rect x={x(box.column)} y={y(box.row)} width={BOX_WIDTH} height={BOX_HEIGHT} rx={6} />
                <text x={x(box.column) + 10} y={y(box.row) + 21} className="do-graph__label">{short(box.label)}</text>
                <text x={x(box.column) + 10} y={y(box.row) + 40} className="do-graph__detail">{detail(box)}</text>
              </g>
            );
            const href = box.node === null ? null : hrefOf(box.node.versionId);
            if (href === null || box.root) {
              return <g key={box.key} aria-hidden="true">{shape}</g>;
            }
            return (
              <a key={box.key} href={href} aria-label={name(box.key)} className="do-graph__link"
                onClick={(event) => {
                  if (!event.metaKey && !event.ctrlKey && !event.shiftKey && event.button === 0) {
                    event.preventDefault();
                    navigate(href);
                  }
                }}>
                {shape}
              </a>
            );
          })}
        </svg>
      </div>
      <p className="do-field__hint">{t('lineage.legend')}</p>
      <div id={`${id}-text`}>
        <Heading>{t('lineage.text')}</Heading>
        {graph.edges.length === 0
          ? <p>{t('lineage.noEdges')}</p>
          : (
            <ol className="do-graph__text">
              {graph.edges.map((edge) => (
                <li key={edge.edgeId}>
                  {versionLink(edge.targetVersionId)}
                  {' '}
                  {edge.sourceVersionId === null
                    ? how(edge)
                    : <>{t('lineage.derivedFrom')} {versionLink(edge.sourceVersionId)} {how(edge)}</>}
                  {' '}
                  {t('lineage.byJob', { job: edge.jobId.slice(0, 8) })}
                </li>
              ))}
            </ol>
          )}
      </div>
    </div>
  );
}
