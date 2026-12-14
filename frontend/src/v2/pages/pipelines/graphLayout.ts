import type { Graph } from '../../api/types.ts';
import { t } from '../../i18n/messages.ts';

export const BOX_WIDTH = 140;
export const BOX_HEIGHT = 52;
export const COLUMN_GAP = 48;
export const ROW_GAP = 20;
export const MARGIN = 12;
export const LANE_GAP = 12;

type Kind = 'input' | 'node' | 'output';

export interface Box {
  key: string;
  kind: Kind;
  label: string;
  detail: string;
  column: number;
  row: number;
}

interface Line {
  from: string;
  to: string;
  data: boolean;
}

/**
 * Places the graph in columns: inputs first, each node one column after the latest node or input
 * it reads or waits for (the plan order is a topological order), outputs last. Pure, so it is tested
 * without a browser.
 */
export function layout(graph: Graph): { boxes: Box[]; lines: Line[]; columns: number; rows: number } {
  const nodeIds = new Set(graph.nodes.map((node) => node.id));
  const keyOf = (name: string) => (nodeIds.has(name) ? `node:${name}` : `input:${name}`);
  const columnOf = new Map<string, number>();
  graph.inputs.forEach((input) => { columnOf.set(`input:${input.alias}`, 0); });

  const lines: Line[] = graph.edges.map((edge) => ({ from: keyOf(edge.from), to: `node:${edge.to}`, data: edge.data }));
  const order = [...graph.plan, ...graph.nodes.map((node) => node.id).filter((id) => !graph.plan.includes(id))];
  let last = 0;
  for (const id of order) {
    const sources = lines.filter((line) => line.to === `node:${id}`).map((line) => columnOf.get(line.from) ?? 0);
    const column = Math.max(0, ...sources) + 1;
    columnOf.set(`node:${id}`, column);
    last = Math.max(last, column);
  }
  graph.nodes.forEach((node) => {
    if (node.output !== null) {
      lines.push({ from: `node:${node.id}`, to: `output:${node.output}`, data: true });
    }
  });
  graph.outputs.forEach((output) => { columnOf.set(`output:${output.alias}`, last + 1); });

  const rowsUsed = new Map<number, number>();
  const place = (key: string, kind: Kind, label: string, detail: string): Box => {
    const column = columnOf.get(key) ?? 0;
    const row = rowsUsed.get(column) ?? 0;
    rowsUsed.set(column, row + 1);
    return { key, kind, label, detail, column, row };
  };
  const nodesById = new Map(graph.nodes.map((node) => [node.id, node]));
  const boxes = [
    ...graph.inputs.map((input) => place(`input:${input.alias}`, 'input', input.alias, t('graph.kind.input'))),
    ...order.flatMap((id) => {
      const node = nodesById.get(id);
      return node === undefined ? [] : [place(`node:${id}`, 'node', id, node.type)];
    }),
    ...graph.outputs.map((output) => place(`output:${output.alias}`, 'output', output.alias, t('graph.kind.output'))),
  ];
  return {
    boxes,
    lines,
    columns: Math.max(0, ...boxes.map((box) => box.column)) + 1,
    rows: Math.max(1, ...rowsUsed.values()),
  };
}

