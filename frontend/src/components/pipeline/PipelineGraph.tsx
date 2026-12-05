import '@xyflow/react/dist/style.css';

import { Handle, Position, ReactFlow, type Edge, type Node, type NodeProps } from '@xyflow/react';
import { useState } from 'react';

import type { StatusResponse } from '../../types/api.ts';
import { pipelineView, type StepId, type StepView } from './pipelineView.ts';

type StepNode = Node<{ step: StepView }, 'step'>;

const POSITIONS: Readonly<Record<StepId, { x: number; y: number }>> = {
  upload: { x: 0, y: 60 },
  validation: { x: 190, y: 60 },
  classification: { x: 380, y: 0 },
  storage: { x: 570, y: 0 },
  quarantine: { x: 380, y: 130 },
};

const STATE_LABEL: Readonly<Record<StepView['state'], string>> = {
  waiting: 'waiting',
  active: 'in progress',
  done: 'done',
  skipped: 'not used',
  attention: 'needs attention',
};

function StepNodeView({ data }: NodeProps<StepNode>) {
  const { step } = data;
  return (
    <div className={`step step-${step.state}`}>
      <Handle type="target" position={Position.Left} isConnectable={false} />
      <strong>{step.title}</strong>
      <span className="step-state">{STATE_LABEL[step.state]}</span>
      <Handle type="source" position={Position.Right} isConnectable={false} />
    </div>
  );
}

const nodeTypes = { step: StepNodeView };

interface PipelineGraphProps {
  readonly status: StatusResponse | null;
}

/**
 * The fixed, clickable pipeline diagram (handbook chapters 06 and 16). The layout cannot be changed:
 * nodes cannot be dragged, connected or deleted. Every node's look comes from the server's status.
 * A text list of the same steps sits beside it, so the diagram is never the only way to read status.
 */
export function PipelineGraph({ status }: PipelineGraphProps) {
  const view = pipelineView(status);
  const [selected, setSelected] = useState<StepId | null>(null);
  const selectedStep = view.steps.find((step) => step.id === selected) ?? null;

  const nodes: StepNode[] = view.steps.map((step) => ({
    id: step.id,
    type: 'step',
    position: POSITIONS[step.id],
    data: { step },
    draggable: false,
    connectable: false,
    deletable: false,
    ariaLabel: `${step.title}: ${STATE_LABEL[step.state]}`,
  }));
  const taken = (id: StepId) => view.steps.find((step) => step.id === id)?.state !== 'skipped';
  const edges: Edge[] = [
    { id: 'upload-validation', source: 'upload', target: 'validation' },
    { id: 'validation-classification', source: 'validation', target: 'classification' },
    { id: 'classification-storage', source: 'classification', target: 'storage' },
    { id: 'validation-quarantine', source: 'validation', target: 'quarantine' },
  ].map((edge) => ({
    ...edge,
    deletable: false,
    className: taken(edge.target as StepId) ? 'edge-taken' : 'edge-unused',
  }));

  return (
    <div className="pipeline">
      <div className="pipeline-graph" aria-hidden="true">
        <ReactFlow
          nodes={nodes}
          edges={edges}
          nodeTypes={nodeTypes}
          nodesDraggable={false}
          nodesConnectable={false}
          edgesFocusable={false}
          deleteKeyCode={null}
          panOnDrag={false}
          zoomOnScroll={false}
          zoomOnPinch={false}
          zoomOnDoubleClick={false}
          preventScrolling={false}
          fitView
          proOptions={{ hideAttribution: true }}
          onNodeClick={(_, node) => {
            setSelected(node.id as StepId);
          }}
        />
      </div>
      <ol className="pipeline-steps" aria-label="Processing steps">
        {view.steps.map((step) => (
          <li key={step.id} className={`step-${step.state}`}>
            <button
              type="button"
              aria-pressed={selected === step.id}
              onClick={() => {
                setSelected(step.id);
              }}
            >
              {step.title}: {STATE_LABEL[step.state]}
            </button>
          </li>
        ))}
      </ol>
      {selectedStep && (
        <section aria-label={`${selectedStep.title} details`} className="step-details">
          <h3>{selectedStep.title}</h3>
          <p>
            State: <strong>{STATE_LABEL[selectedStep.state]}</strong>
          </p>
          <p>{selectedStep.detail}</p>
        </section>
      )}
    </div>
  );
}
