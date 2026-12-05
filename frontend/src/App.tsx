import { useState } from 'react';

import { BackendCheck } from './components/BackendCheck.tsx';
import { DatasetPanel } from './components/DatasetPanel.tsx';
import { DatasetTable } from './components/DatasetTable.tsx';
import { UploadPanel } from './components/UploadPanel.tsx';

/**
 * Application composition (handbook chapter 16): backend check, upload, the dataset inventory and
 * the selected dataset. React owns only the selection and form state; every durable state is read
 * from the server.
 */
export function App() {
  const [selected, setSelected] = useState<string | null>(null);
  const [inventoryVersion, setInventoryVersion] = useState(0);
  const inventoryChanged = () => {
    setInventoryVersion((n) => n + 1);
  };

  return (
    <main>
      <h1>DataOrbit</h1>
      <BackendCheck />
      <UploadPanel
        onDataset={(id) => {
          setSelected(id);
          inventoryChanged();
        }}
        onStaged={inventoryChanged}
      />
      <DatasetTable selected={selected} onSelect={setSelected} version={String(inventoryVersion)} />
      {selected !== null && (
        <DatasetPanel
          key={selected}
          datasetId={selected}
          onChanged={inventoryChanged}
          version={String(inventoryVersion)}
        />
      )}
    </main>
  );
}
