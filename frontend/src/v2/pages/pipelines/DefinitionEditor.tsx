import { useState } from 'react';

import { ApiError } from '../../api/client.ts';
import { messageFor } from '../../api/errors.ts';
import type { DefinitionCheck, DefinitionError, DefinitionFormat, PipelineVersion } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { SelectField, TextAreaField } from '../../components/fields.tsx';
import { t } from '../../i18n/messages.ts';
import { useSession } from '../../session/context.ts';
import { PipelineGraph } from './PipelineGraph.tsx';
import { pipelineApi } from './pipelineFormat.ts';

/** The problems of a definition, each with the JSON Pointer of what to fix. */
export function DefinitionErrors({ errors }: { errors: readonly DefinitionError[] }) {
  return (
    <ul className="do-definition-errors">
      {errors.map((error, index) => (
        <li key={`${error.field}-${error.code}-${String(index)}`}>
          <code>{error.field === '' ? '/' : error.field}</code> {error.message} <span className="do-field__hint">({error.code})</span>
        </li>
      ))}
    </ul>
  );
}

/**
 * Writes a pipeline definition in YAML or JSON: the server checks it without storing it, and
 * stores it as the active version or as a draft. The server's checks are the only ones: this page
 * never parses the definition itself.
 */
export function DefinitionEditor({
  workspaceId,
  initialFormat = 'YAML',
  initialText = '',
  saveLabel,
  onSave,
}: {
  workspaceId: string;
  initialFormat?: DefinitionFormat;
  initialText?: string;
  saveLabel: string;
  onSave: (format: DefinitionFormat, definition: string, draft: boolean) => Promise<PipelineVersion>;
}) {
  const { api } = useSession();
  const [format, setFormat] = useState<DefinitionFormat>(initialFormat);
  const [text, setText] = useState(initialText);
  const [check, setCheck] = useState<DefinitionCheck | null>(null);
  const [errors, setErrors] = useState<DefinitionError[]>([]);
  const [failure, setFailure] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const empty = text.trim() === '';

  const validate = async () => {
    setBusy(true);
    setFailure(null);
    try {
      const result = await api.post<DefinitionCheck>(pipelineApi.validate(workspaceId), { format, definition: text });
      setCheck(result);
      setErrors(result.errors);
    } catch (error) {
      setCheck(null);
      setFailure(messageFor(error));
    } finally {
      setBusy(false);
    }
  };

  const save = async (draft: boolean) => {
    setBusy(true);
    setFailure(null);
    try {
      await onSave(format, text, draft);
    } catch (error) {
      setCheck(null);
      if (error instanceof ApiError && error.problem?.fieldErrors !== undefined && error.problem.fieldErrors.length > 0) {
        setErrors(error.problem.fieldErrors);
      }
      setFailure(messageFor(error));
      setBusy(false);
    }
  };

  return (
    <div className="do-inline-form">
      <SelectField
        label={t('definition.format')}
        value={format}
        options={[{ value: 'YAML', label: 'YAML' }, { value: 'JSON', label: 'JSON' }]}
        onChange={(event) => {
          setFormat(event.target.value as DefinitionFormat);
          setCheck(null);
        }}
      />
      <TextAreaField
        label={t('definition.text')}
        hint={t('definition.hint')}
        rows={18}
        value={text}
        error={errors.length > 0 ? t('definition.hasErrors', { count: errors.length }) : null}
        onChange={(event) => {
          setText(event.target.value);
          setCheck(null);
        }}
      />
      <div className="do-actions">
        <Button disabled={busy || empty} onClick={() => void validate()}>{t('definition.check')}</Button>
        <Button variant="primary" disabled={busy || empty} onClick={() => void save(false)}>{saveLabel}</Button>
        <Button disabled={busy || empty} onClick={() => void save(true)}>{t('definition.saveDraft')}</Button>
      </div>
      <div role="status" aria-live="polite">
        {failure !== null && <p className="do-error">{failure}</p>}
        {check?.valid === true && <p>{t('definition.valid', { name: check.name ?? '' })}</p>}
      </div>
      {errors.length > 0 && (
        <section aria-labelledby="definition-errors">
          <h2 id="definition-errors">{t('definition.errors')}</h2>
          <DefinitionErrors errors={errors} />
        </section>
      )}
      {check?.valid === true && check.graph !== null && (
        <section aria-labelledby="definition-preview">
          <h2 id="definition-preview">{t('definition.preview')}</h2>
          <PipelineGraph graph={check.graph} />
        </section>
      )}
    </div>
  );
}
