import type { LineageEdge, LineageGraphBody, LineageNode } from '../../api/types.ts';

export const BOX_WIDTH = 168;
export const BOX_HEIGHT = 52;
export const COLUMN_GAP = 56;
export const ROW_GAP = 20;
export const MARGIN = 12;

export interface LineageBox {
  key: string;
  /** A version of the catalog, or an external source such as an uploaded file. */
  kind: 'version' | 'external';
  node: LineageNode | null;
  label: string;
  column: number;
  row: number;
  root: boolean;
}

export interface LineageLine {
  key: string;
  from: string;
  to: string;
  edge: LineageEdge;
}

/** The key of an edge's source box: the version, or the edge itself for an external source. */
export function sourceKey(edge: LineageEdge): string {
  return edge.sourceVersionId ?? `external:${edge.edgeId}`;
}

/**
 * Places a lineage graph in columns by distance from the root: sources to the left, versions
 * created from it to the right, each external source just before the version it was ingested
 * into. Within a column, boxes are sorted by name. Pure, so it is tested without a browser.
 */
export function layoutLineage(graph: LineageGraphBody): {
  boxes: LineageBox[];
  lines: LineageLine[];
  columns: number;
  rows: number;
} {
  const nodes = new Map(graph.nodes.map((node) => [node.versionId, node]));
  const column = new Map<string, number>([[graph.rootVersionId, 0]]);
  const walk = (next: (key: string) => { key: string; step: number }[]) => {
    let frontier = [graph.rootVersionId];
    while (frontier.length > 0) {
      const following: string[] = [];
      for (const key of frontier) {
        const at = column.get(key) ?? 0;
        for (const { key: other, step } of next(key)) {
          if (!column.has(other)) {
            column.set(other, at + step);
            following.push(other);
          }
        }
      }
      frontier = following;
    }
  };
  const versionEdges = graph.edges.filter((edge) => edge.sourceVersionId !== null);
  walk((key) => versionEdges.filter((edge) => edge.targetVersionId === key)
    .map((edge) => ({ key: edge.sourceVersionId ?? '', step: -1 })));
  walk((key) => versionEdges.filter((edge) => edge.sourceVersionId === key)
    .map((edge) => ({ key: edge.targetVersionId, step: 1 })));
  graph.edges.forEach((edge) => {
    if (!column.has(edge.targetVersionId)) {
      column.set(edge.targetVersionId, 0);
    }
    if (edge.sourceVersionId === null) {
      column.set(sourceKey(edge), (column.get(edge.targetVersionId) ?? 0) - 1);
    } else if (!column.has(edge.sourceVersionId)) {
      column.set(edge.sourceVersionId, (column.get(edge.targetVersionId) ?? 0) - 1);
    }
  });
  const first = Math.min(0, ...column.values());

  const labelOf = (key: string): string => {
    const node = nodes.get(key);
    if (node !== undefined) {
      return `${node.assetName} v${String(node.versionNumber)}`;
    }
    const external = graph.edges.find((edge) => sourceKey(edge) === key);
    return external?.sourceLabel ?? key;
  };
  const keys = [...column.keys()].sort((a, b) =>
    (column.get(a) ?? 0) - (column.get(b) ?? 0) || labelOf(a).localeCompare(labelOf(b)) || a.localeCompare(b));
  const rowsUsed = new Map<number, number>();
  const boxes = keys.map((key): LineageBox => {
    const at = (column.get(key) ?? 0) - first;
    const row = rowsUsed.get(at) ?? 0;
    rowsUsed.set(at, row + 1);
    const node = nodes.get(key) ?? null;
    return {
      key,
      kind: key.startsWith('external:') ? 'external' : 'version',
      node,
      label: labelOf(key),
      column: at,
      row,
      root: key === graph.rootVersionId,
    };
  });
  const lines = graph.edges.map((edge) => ({ key: edge.edgeId, from: sourceKey(edge), to: edge.targetVersionId, edge }));
  return {
    boxes,
    lines,
    columns: Math.max(0, ...boxes.map((box) => box.column)) + 1,
    rows: Math.max(1, ...rowsUsed.values()),
  };
}
