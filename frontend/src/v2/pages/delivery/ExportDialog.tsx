import { useState } from 'react';

import type { Export, ExportDestination } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { Dialog } from '../../components/Dialog.tsx';
import { ErrorMessage } from '../../components/feedback.tsx';
import { SelectField } from '../../components/fields.tsx';
import { t } from '../../i18n/messages.ts';
import { useSession } from '../../session/context.ts';
import { deliveryApi } from './deliveryFormat.ts';

const DESTINATIONS: readonly ExportDestination[] = ['FILE'];

/**
 * The export dialog (specification 09, Delivery): choose a destination and request the export. The
 * export runs as a job; its status, size and checksum appear in the delivery history.
 */
export function ExportDialog({ open, workspaceId, assetId, versionNumber, label, onClose, onRequested }: {
  open: boolean;
  workspaceId: string;
  assetId: string;
  versionNumber: number;
  /** The version's name, for the dialog's title. */
  label: string;
  onClose: () => void;
  onRequested: (created: Export) => void;
}) {
  const { api } = useSession();
  const [destination, setDestination] = useState<ExportDestination>('FILE');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const submit = async () => {
    setBusy(true);
    setError(null);
    try {
      const created = await api.post<Export>(deliveryApi.request(workspaceId, assetId, versionNumber), { destination });
      onRequested(created);
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      open={open}
      title={t('export.title', { name: label })}
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" onClick={() => { void submit(); }} disabled={busy}>
            {busy ? t('export.requesting') : t('export.request')}
          </Button>
        </>
      }
    >
      <p>{t('export.intro')}</p>
      <SelectField label={t('delivery.destination')} value={destination}
        hint={t(`destinationHint.${destination}`)}
        options={DESTINATIONS.map((value) => ({ value, label: t(`destination.${value}`) }))}
        onChange={(event) => { setDestination(event.target.value as ExportDestination); }} />
      {error !== null && <ErrorMessage error={error} />}
    </Dialog>
  );
}
