import { useId } from 'react';

import type { Graph } from '../../api/types.ts';
import { t } from '../../i18n/messages.ts';
import { BOX_HEIGHT, BOX_WIDTH, COLUMN_GAP, LANE_GAP, layout, MARGIN, ROW_GAP } from './graphLayout.ts';

const LABEL_LENGTH = 16;

function short(text: string): string {
  return text.length > LABEL_LENGTH ? `${text.slice(0, LABEL_LENGTH - 1)}…` : text;
}

const x = (column: number) => MARGIN + column * (BOX_WIDTH + COLUMN_GAP);
const y = (row: number) => MARGIN + row * (BOX_HEIGHT + ROW_GAP);

/**
 * The read-only graph of a pipeline version as the server drew it from the stored definition
 * (book 3.6). Drawn as SVG for sighted users, with the same graph as an ordered text list in plan
 * order, so nothing is only in the picture (specification 09, principle 4).
 */
export function PipelineGraph({ graph }: { graph: Graph }) {
  const id = useId();
  const { boxes, lines, columns, rows } = layout(graph);
  const where = new Map(boxes.map((box) => [box.key, box]));
  const width = MARGIN * 2 + columns * BOX_WIDTH + (columns - 1) * COLUMN_GAP;
  // An edge that skips a column runs in its own lane below the boxes, so it never passes behind one.
  const lanes = new Map<string, number>();
  lines.forEach((line) => {
    const from = where.get(line.from);
    const to = where.get(line.to);
    if (from !== undefined && to !== undefined && to.column - from.column > 1) {
      lanes.set(`${line.from}->${line.to}`, lanes.size);
    }
  });
  const boxesBottom = MARGIN + rows * BOX_HEIGHT + (rows - 1) * ROW_GAP;
  const height = boxesBottom + MARGIN + lanes.size * LANE_GAP;
  const sourcesOf = (nodeId: string, data: boolean) =>
    graph.edges.filter((edge) => edge.to === nodeId && edge.data === data).map((edge) => edge.from);

  return (
    <div className="do-graph">
      <div className="do-graph__canvas" role="region" aria-labelledby={`${id}-title`} tabIndex={0}>
        <svg width={width} height={height} viewBox={`0 0 ${String(width)} ${String(height)}`} role="img"
          aria-labelledby={`${id}-title`} aria-describedby={`${id}-text`}>
          <title id={`${id}-title`}>{t('graph.title')}</title>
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
            const lane = lanes.get(`${line.from}->${line.to}`);
            const bend = (x2 - x1) / 2;
            const d = lane === undefined
              ? `M ${String(x1)} ${String(y1)} C ${String(x1 + bend)} ${String(y1)}, ${String(x2 - bend)} ${String(y2)}, ${String(x2)} ${String(y2)}`
              : `M ${String(x1)} ${String(y1)} H ${String(x1 + COLUMN_GAP / 3)} V ${String(boxesBottom + (lane + 1) * LANE_GAP)} `
                + `H ${String(x2 - COLUMN_GAP / 3)} V ${String(y2)} H ${String(x2)}`;
            return (
              <path key={`${line.from}->${line.to}`} d={d}
                className={line.data ? 'do-graph__edge' : 'do-graph__edge do-graph__edge--order'} markerEnd={`url(#${id}-arrow)`} />
            );
          })}
          {boxes.map((box) => (
            <g key={box.key} className={`do-graph__box do-graph__box--${box.kind}`}>
              <rect x={x(box.column)} y={y(box.row)} width={BOX_WIDTH} height={BOX_HEIGHT} rx={6} />
              <text x={x(box.column) + 10} y={y(box.row) + 21} className="do-graph__label">{short(box.label)}</text>
              <text x={x(box.column) + 10} y={y(box.row) + 40} className="do-graph__detail">{box.detail}</text>
            </g>
          ))}
        </svg>
      </div>
      <p className="do-field__hint">{t('graph.legend')}</p>
      <div id={`${id}-text`}>
        <h3>{t('graph.text')}</h3>
        <ol className="do-graph__text">
          {graph.inputs.map((input) => (
            <li key={`input:${input.alias}`}>
              {t('graph.inputLine', {
                alias: input.alias,
                asset: input.asset,
                version: input.version === null ? t('graph.latest') : t('graph.version', { number: input.version }),
              })}
            </li>
          ))}
          {boxes.filter((box) => box.kind === 'node').map((box) => {
            const node = graph.nodes.find((n) => n.id === box.label);
            const reads = sourcesOf(box.label, true);
            const waits = sourcesOf(box.label, false);
            return (
              <li key={box.key}>
                {t('graph.nodeLine', { id: box.label, type: node?.type ?? '', summary: node?.summary ?? '' })}
                {reads.length > 0 && ` ${t('graph.reads', { sources: reads.join(', ') })}`}
                {waits.length > 0 && ` ${t('graph.waits', { sources: waits.join(', ') })}`}
                {node?.output != null && ` ${t('graph.writes', { output: node.output })}`}
              </li>
            );
          })}
          {graph.outputs.map((output) => (
            <li key={`output:${output.alias}`}>
              {t('graph.outputLine', { alias: output.alias, asset: output.asset, format: output.format })}
            </li>
          ))}
        </ol>
      </div>
    </div>
  );
}
