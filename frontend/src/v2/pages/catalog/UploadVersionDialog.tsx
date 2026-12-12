import { type SyntheticEvent, useState } from 'react';

import { ApiError } from '../../api/client.ts';
import { messageFor } from '../../api/errors.ts';
import { type Asset, type AssetVersion, type FormatId, formatIds } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { Dialog } from '../../components/Dialog.tsx';
import { SelectField, TextField } from '../../components/fields.tsx';
import { t } from '../../i18n/messages.ts';
import { useSession } from '../../session/context.ts';
import { catalogApi, formatLabel } from './catalogFormat.ts';

/** One problem of {@code CONTENT_INVALID} (specification 05). */
interface ContentIssue {
  code: string;
  severity: string;
  message: string;
  line: number | null;
}

const EXTENSIONS: Readonly<Record<string, FormatId>> = {
  csv: 'csv',
  tsv: 'csv',
  json: 'json',
  jsonl: 'jsonl',
  ndjson: 'jsonl',
  parquet: 'parquet',
};

function formatOf(fileName: string): FormatId {
  const extension = fileName.includes('.') ? fileName.slice(fileName.lastIndexOf('.') + 1).toLowerCase() : '';
  return EXTENSIONS[extension] ?? 'csv';
}

/**
 * Uploads a new version of an asset. The format is suggested from the file's extension and the CSV
 * dialect is declared; the server checks the content. While the request runs the dialog says that
 * the file is being sent and checked: the browser's fetch reports no byte progress, so no
 * percentage is shown (specification 09, principle 5). A lost response is uncertain: the version
 * list is reloaded instead of sending again. Mounted only while open, so each opening starts empty.
 */
export function UploadVersionDialog({
  workspaceId,
  asset,
  onClose,
  onUploaded,
  onLost,
}: {
  workspaceId: string;
  asset: Asset;
  onClose: () => void;
  onUploaded: (version: AssetVersion) => void;
  onLost: () => void;
}) {
  const { api } = useSession();
  const [file, setFile] = useState<File | null>(null);
  const [format, setFormat] = useState<FormatId>('csv');
  const [delimiter, setDelimiter] = useState(',');
  const [comments, setComments] = useState('none');
  const [sending, setSending] = useState(false);
  const [fileError, setFileError] = useState<string | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [issues, setIssues] = useState<{ items: ContentIssue[]; truncated: boolean } | null>(null);

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    if (file === null) {
      setFileError(t('upload.chooseFile'));
      return;
    }
    setFileError(null);
    setFailure(null);
    setIssues(null);
    const query = new URLSearchParams({ format });
    if (format === 'csv') {
      query.set('delimiter', delimiter);
      query.set('comments', comments);
    }
    setSending(true);
    try {
      const version = await api.upload<AssetVersion>(`${catalogApi.versions(workspaceId, asset.assetId)}?${query.toString()}`, file);
      onUploaded(version);
    } catch (error) {
      if (error instanceof ApiError && error.status === 0) {
        onLost();
      } else if (error instanceof ApiError && error.code === 'CONTENT_INVALID') {
        const body = error.problem as unknown as { issues?: ContentIssue[]; issuesTruncated?: boolean };
        setIssues({ items: body.issues ?? [], truncated: body.issuesTruncated === true });
      } else {
        setFailure(messageFor(error));
      }
    } finally {
      setSending(false);
    }
  };

  return (
    <Dialog
      open
      title={t('asset.upload')}
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" type="submit" form="upload-version-form" disabled={sending}>
            {t('upload.submit')}
          </Button>
        </>
      }
    >
      <form id="upload-version-form" noValidate onSubmit={(event) => void submit(event)}>
        {failure !== null && (
          <p role="alert" className="do-error">{failure}</p>
        )}
        {issues !== null && (
          <div role="alert" className="do-error">
            <p>{t('upload.invalid')}</p>
            <ul>
              {issues.items.map((issue, index) => (
                <li key={`${issue.code}-${String(index)}`}>
                  {issue.line === null
                    ? t('upload.issueNoLine', { message: issue.message })
                    : t('upload.issue', { line: issue.line, message: issue.message })}
                </li>
              ))}
            </ul>
            {issues.truncated && <p>{t('upload.truncated')}</p>}
          </div>
        )}
        <TextField
          label={t('upload.file')}
          type="file"
          error={fileError}
          onChange={(event) => {
            const chosen = event.target.files?.[0] ?? null;
            setFile(chosen);
            if (chosen !== null) {
              setFormat(formatOf(chosen.name));
              if (chosen.name.toLowerCase().endsWith('.tsv')) {
                setDelimiter('tab');
              }
            }
          }}
        />
        <SelectField
          label={t('upload.format')}
          value={format}
          options={formatIds.map((id) => ({ value: id, label: formatLabel(id) }))}
          onChange={(event) => { setFormat(event.target.value as FormatId); }}
        />
        {format === 'csv' && (
          <>
            <SelectField
              label={t('upload.delimiter')}
              value={delimiter}
              options={[
                { value: ',', label: t('upload.delimiterComma') },
                { value: ';', label: t('upload.delimiterSemicolon') },
                { value: '|', label: t('upload.delimiterPipe') },
                { value: 'tab', label: t('upload.delimiterTab') },
              ]}
              onChange={(event) => { setDelimiter(event.target.value); }}
            />
            <SelectField
              label={t('upload.comments')}
              value={comments}
              options={[
                { value: 'none', label: t('upload.commentsNone') },
                { value: 'hash', label: t('upload.commentsHash') },
              ]}
              onChange={(event) => { setComments(event.target.value); }}
            />
          </>
        )}
        {sending && (
          <p role="status" aria-live="polite">{t('upload.uploading')}</p>
        )}
      </form>
    </Dialog>
  );
}
