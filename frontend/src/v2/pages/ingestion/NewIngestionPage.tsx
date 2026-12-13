import { type SyntheticEvent, useEffect, useState } from 'react';

import { ApiError } from '../../api/client.ts';
import { messageFor } from '../../api/errors.ts';
import { type Asset, type FormatId, formatIds, type IngestionRequest, type PageBody, type Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { SelectField, TextField } from '../../components/fields.tsx';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { navigate } from '../../router.ts';
import { useSession } from '../../session/context.ts';
import { catalogApi, formatLabel, formatOf } from '../catalog/catalogFormat.ts';
import { formatOptionsOf, ingestionApi, ingestionPaths, suggestDialect } from './ingestionFormat.ts';
import { sendAndSubmit } from './sendContent.ts';

const FILE_UPLOAD = 'file-upload';
const HEAD_BYTES = 4096;

type Phase = { kind: 'idle' } | { kind: 'sending'; percent: number | null } | { kind: 'submitting' };

/**
 * Starts an ingestion (specification 09, Ingestion): a file, a new or existing target asset, the
 * format suggested from the extension and, for CSV, a dialect suggested from the file's first bytes
 * and declared by the user. The file is sent with the browser's measured progress, then submitted;
 * processing itself shows only its step and measured progress on the request page.
 */
export function NewIngestionPage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const toast = useToast();
  const [file, setFile] = useState<File | null>(null);
  const [targetKind, setTargetKind] = useState<'new' | 'existing'>('new');
  const [assetName, setAssetName] = useState('');
  const [assetId, setAssetId] = useState('');
  const [assets, setAssets] = useState<Asset[]>([]);
  const [format, setFormat] = useState<FormatId>('csv');
  const [delimiter, setDelimiter] = useState(',');
  const [comments, setComments] = useState('none');
  const [suggestion, setSuggestion] = useState<{ delimiter: string; comments: string } | null>(null);
  const [phase, setPhase] = useState<Phase>({ kind: 'idle' });
  const [fileError, setFileError] = useState<string | null>(null);
  const [assetError, setAssetError] = useState<string | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [created, setCreated] = useState<IngestionRequest | null>(null);

  useEffect(() => {
    api
      .get<PageBody<Asset>>(`${catalogApi.assets(workspace.workspaceId)}?state=ACTIVE&sort=name,asc&size=100`)
      .then((body) => { setAssets(body.items); })
      .catch(() => undefined);
  }, [api, workspace.workspaceId]);

  const choose = (chosen: File | null) => {
    setFile(chosen);
    setSuggestion(null);
    if (chosen === null) {
      return;
    }
    const suggestedFormat = formatOf(chosen.name);
    setFormat(suggestedFormat);
    if (suggestedFormat === 'csv') {
      void chosen.slice(0, HEAD_BYTES).text().then((head) => {
        const dialect = suggestDialect(head);
        setDelimiter(dialect.delimiter);
        setComments(dialect.comments);
        setSuggestion(dialect);
      });
    }
  };

  const start = async (event: SyntheticEvent) => {
    event.preventDefault();
    setFileError(file === null ? t('upload.chooseFile') : null);
    setAssetError(targetKind === 'existing' && assetId === '' ? t('ingestion.chooseAsset') : null);
    if (file === null || (targetKind === 'existing' && assetId === '')) {
      return;
    }
    setFailure(null);
    setPhase({ kind: 'sending', percent: null });
    let request: IngestionRequest;
    try {
      request = await api.post<IngestionRequest>(ingestionApi.requests(workspace.workspaceId), {
        connectorId: FILE_UPLOAD,
        targetAssetId: targetKind === 'existing' ? assetId : null,
        targetAssetName: targetKind === 'new' ? (assetName.trim() === '' ? null : assetName.trim()) : null,
        originalFilename: file.name,
        declaredSizeBytes: file.size,
        formatId: format,
        formatOptions: formatOptionsOf(format, delimiter, comments),
      });
    } catch (error) {
      setPhase({ kind: 'idle' });
      setFailure(error instanceof ApiError && error.status === 0 ? t('ingestion.lostCreate') : messageFor(error));
      return;
    }
    setCreated(request);
    const result = await sendAndSubmit(api, workspace.workspaceId, request.requestId, file,
      (percent) => { setPhase({ kind: 'sending', percent }); },
      () => { setPhase({ kind: 'submitting' }); });
    if (result.kind === 'failed') {
      setPhase({ kind: 'idle' });
      setFailure(messageFor(result.error));
      return;
    }
    if (result.kind === 'submitted') {
      toast.show(t('ingestion.submitted'));
    } else if (result.lost) {
      toast.show(t('ingestion.lost'), 'warning');
    }
    navigate(ingestionPaths.request(workspace.workspaceId, request.requestId));
  };

  const busy = phase.kind !== 'idle';
  return (
    <>
      <p>
        <Link href={ingestionPaths.list(workspace.workspaceId)}>{t('ingestion.backToList')}</Link>
      </p>
      <h1>{t('ingestion.new')}</h1>
      <form className="do-inline-form" noValidate onSubmit={(event) => void start(event)}>
        {failure !== null && (
          <div role="alert" className="do-error">
            <p>{failure}</p>
            {created !== null && (
              <Link href={ingestionPaths.request(workspace.workspaceId, created.requestId)}>{t('ingestion.openRequest')}</Link>
            )}
          </div>
        )}
        <TextField
          label={t('upload.file')}
          type="file"
          error={fileError}
          disabled={busy}
          onChange={(event) => { choose(event.target.files?.[0] ?? null); }}
        />
        <SelectField
          label={t('ingestion.targetKind')}
          value={targetKind}
          disabled={busy}
          options={[
            { value: 'new', label: t('ingestion.targetNew') },
            { value: 'existing', label: t('ingestion.targetExisting') },
          ]}
          onChange={(event) => { setTargetKind(event.target.value as 'new' | 'existing'); }}
        />
        {targetKind === 'new' ? (
          <TextField
            label={t('ingestion.assetName')}
            hint={t('ingestion.assetNameHint')}
            value={assetName}
            disabled={busy}
            onChange={(event) => { setAssetName(event.target.value); }}
          />
        ) : (
          <SelectField
            label={t('ingestion.asset')}
            value={assetId}
            error={assetError}
            disabled={busy}
            hint={assets.length === 0 ? t('ingestion.noAssets') : undefined}
            options={[
              { value: '', label: t('ingestion.chooseAsset') },
              ...assets.map((asset) => ({ value: asset.assetId, label: asset.name })),
            ]}
            onChange={(event) => { setAssetId(event.target.value); }}
          />
        )}
        <SelectField
          label={t('upload.format')}
          value={format}
          disabled={busy}
          options={formatIds.map((id) => ({ value: id, label: formatLabel(id) }))}
          onChange={(event) => { setFormat(event.target.value as FormatId); }}
        />
        {format === 'csv' && (
          <>
            {suggestion !== null && (
              <p className="do-notice">
                {t('ingestion.suggested', {
                  delimiter: delimiterLabel(suggestion.delimiter),
                  comments: t(suggestion.comments === 'hash' ? 'upload.commentsHash' : 'upload.commentsNone'),
                })}
              </p>
            )}
            <SelectField
              label={t('upload.delimiter')}
              value={delimiter}
              disabled={busy}
              options={[',', ';', '|', 'tab'].map((value) => ({ value, label: delimiterLabel(value) }))}
              onChange={(event) => { setDelimiter(event.target.value); }}
            />
            <SelectField
              label={t('upload.comments')}
              value={comments}
              disabled={busy}
              options={[
                { value: 'none', label: t('upload.commentsNone') },
                { value: 'hash', label: t('upload.commentsHash') },
              ]}
              onChange={(event) => { setComments(event.target.value); }}
            />
          </>
        )}
        <Button variant="primary" type="submit" disabled={busy}>{t('ingestion.start')}</Button>
        <div role="status" aria-live="polite">
          {phase.kind === 'sending' && (phase.percent === null
            ? <p>{t('ingestion.sendingUnknown')}</p>
            : (
              <>
                <p>{t('ingestion.sending', { percent: phase.percent })}</p>
                <progress className="do-progress" max={100} value={phase.percent} aria-label={t('ingestion.sendingUnknown')} />
              </>
            ))}
          {phase.kind === 'submitting' && <p>{t('ingestion.submitting')}</p>}
        </div>
      </form>
    </>
  );
}

function delimiterLabel(value: string): string {
  switch (value) {
    case ';':
      return t('upload.delimiterSemicolon');
    case '|':
      return t('upload.delimiterPipe');
    case 'tab':
      return t('upload.delimiterTab');
    default:
      return t('upload.delimiterComma');
  }
}
