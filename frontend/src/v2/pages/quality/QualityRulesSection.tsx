import { useCallback, useEffect, useState } from 'react';

import { ApiError } from '../../api/client.ts';
import { messageFor } from '../../api/errors.ts';
import { type QualityRule, type QualityRules, type RuleSeverity, type RuleType, ruleTypes } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { SelectField, TextField } from '../../components/fields.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useSession } from '../../session/context.ts';
import { describeRule, needsColumn, qualityApi } from './qualityFormat.ts';

/** A rule being edited: numbers and lists as the text typed. */
interface Draft {
  type: RuleType;
  column: string;
  min: string;
  max: string;
  pattern: string;
  values: string;
  severity: RuleSeverity;
}

const EMPTY: Draft = { type: 'NOT_NULL', column: '', min: '', max: '', pattern: '', values: '', severity: 'ERROR' };

function draftOf(rule: QualityRule): Draft {
  return {
    type: rule.type,
    column: rule.column ?? '',
    min: rule.min === null || rule.min === undefined ? '' : String(rule.min),
    max: rule.max === null || rule.max === undefined ? '' : String(rule.max),
    pattern: rule.pattern ?? '',
    values: (rule.values ?? []).join(', '),
    severity: rule.severity ?? 'ERROR',
  };
}

function ruleOf(draft: Draft): QualityRule {
  const number = (text: string) => (text.trim() === '' ? null : Number(text));
  const rule: QualityRule = { type: draft.type, severity: draft.severity };
  if (needsColumn(draft.type)) {
    rule.column = draft.column.trim();
  }
  if (draft.type === 'RANGE' || draft.type === 'ROW_COUNT') {
    rule.min = number(draft.min);
    rule.max = number(draft.max);
  }
  if (draft.type === 'PATTERN') {
    rule.pattern = draft.pattern;
  }
  if (draft.type === 'ALLOWED_VALUES') {
    rule.values = draft.values.split(',').map((value) => value.trim()).filter((value) => value !== '');
  }
  return rule;
}

/**
 * The quality rules of an asset (specification 09, Quality): the current revision as plain
 * sentences, and for members an editor that saves a new revision used by the next ingestions.
 */
export function QualityRulesSection({ workspaceId, assetId, canWrite }: { workspaceId: string; assetId: string; canWrite: boolean }) {
  const { api } = useSession();
  const toast = useToast();
  const [rules, setRules] = useState<QualityRules | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [drafts, setDrafts] = useState<Draft[] | null>(null);
  const [saving, setSaving] = useState(false);
  const [problems, setProblems] = useState<string[]>([]);
  const path = qualityApi.rules(workspaceId, assetId);

  const load = useCallback(() => {
    api.get<QualityRules>(path).then(setRules).catch((failure: unknown) => { setError(failure); });
  }, [api, path]);
  useEffect(load, [load]);

  const save = async () => {
    if (drafts === null) {
      return;
    }
    setSaving(true);
    setProblems([]);
    try {
      const saved = await api.put<QualityRules>(path, { rules: drafts.map(ruleOf) });
      setRules(saved);
      setDrafts(null);
      toast.show(t('quality.saved', { revision: saved.revision }));
    } catch (failure) {
      const fieldErrors = failure instanceof ApiError ? (failure.problem?.fieldErrors ?? []) : [];
      setProblems(fieldErrors.length === 0 ? [messageFor(failure)] : fieldErrors.map((fieldError) => {
        const match = /^\/rules\/(\d+)\/?(\w*)/.exec(fieldError.field);
        return match === null
          ? t('quality.listError', { code: fieldError.code })
          : t('quality.fieldError', { number: Number(match[1]) + 1, field: match[2] ?? '', code: fieldError.code });
      }));
    } finally {
      setSaving(false);
    }
  };

  const update = (index: number, change: Partial<Draft>) => {
    setDrafts((current) => current?.map((draft, i) => (i === index ? { ...draft, ...change } : draft)) ?? null);
  };

  return (
    <section aria-labelledby="quality-rules">
      <h2 id="quality-rules">{t('quality.rules')}</h2>
      <p>{t('quality.rulesIntro')}</p>
      {error !== null && <ErrorMessage error={error} />}
      {rules === null && error === null && <Skeleton lines={2} />}
      {rules !== null && drafts === null && (
        <>
          {rules.revision > 0 && <p>{t('quality.revision', { revision: rules.revision })}</p>}
          {rules.rules.length === 0 ? <EmptyState title={t('quality.noRules')} /> : (
            <ul>
              {rules.rules.map((rule, index) => (
                <li key={rule.ruleId ?? String(index)}>
                  {describeRule(rule)}{' '}
                  <StatusBadge tone={rule.severity === 'WARNING' ? 'warning' : 'danger'} label={t(`severity.${rule.severity ?? 'ERROR'}`)} />
                </li>
              ))}
            </ul>
          )}
          {canWrite && (
            <div className="do-actions">
              <Button onClick={() => { setDrafts(rules.rules.map(draftOf)); }}>{t('quality.editRules')}</Button>
            </div>
          )}
        </>
      )}
      {drafts !== null && (
        <form noValidate onSubmit={(event) => { event.preventDefault(); void save(); }}>
          {problems.length > 0 && (
            <div role="alert" className="do-error">
              <ul>{problems.map((problem) => <li key={problem}>{problem}</li>)}</ul>
            </div>
          )}
          {drafts.map((draft, index) => (
            <fieldset key={String(index)} className="do-filters__group do-rule">
              <legend>{t('quality.rule', { number: index + 1 })}</legend>
              <SelectField label={t('quality.ruleType')} value={draft.type}
                options={ruleTypes.map((type) => ({ value: type, label: t(`ruleType.${type}`) }))}
                onChange={(event) => { update(index, { type: event.target.value as RuleType }); }} />
              {needsColumn(draft.type) && (
                <TextField label={t('quality.column')} value={draft.column}
                  onChange={(event) => { update(index, { column: event.target.value }); }} />
              )}
              {(draft.type === 'RANGE' || draft.type === 'ROW_COUNT') && (
                <>
                  <TextField label={t('quality.min')} inputMode="decimal" value={draft.min}
                    onChange={(event) => { update(index, { min: event.target.value }); }} />
                  <TextField label={t('quality.max')} inputMode="decimal" value={draft.max}
                    onChange={(event) => { update(index, { max: event.target.value }); }} />
                </>
              )}
              {draft.type === 'PATTERN' && (
                <TextField label={t('quality.pattern')} hint={t('quality.patternHint')} value={draft.pattern}
                  onChange={(event) => { update(index, { pattern: event.target.value }); }} />
              )}
              {draft.type === 'ALLOWED_VALUES' && (
                <TextField label={t('quality.values')} hint={t('quality.valuesHint')} value={draft.values}
                  onChange={(event) => { update(index, { values: event.target.value }); }} />
              )}
              <SelectField label={t('quality.severity')} value={draft.severity}
                options={[{ value: 'ERROR', label: t('severity.ERROR') }, { value: 'WARNING', label: t('severity.WARNING') }]}
                onChange={(event) => { update(index, { severity: event.target.value as RuleSeverity }); }} />
              <Button variant="ghost" onClick={() => { setDrafts(drafts.filter((_, i) => i !== index)); }}>
                {t('quality.removeRule', { number: index + 1 })}
              </Button>
            </fieldset>
          ))}
          <div className="do-actions">
            <Button onClick={() => { setDrafts([...drafts, EMPTY]); }}>{t('quality.addRule')}</Button>
            <Button onClick={() => { setDrafts(null); setProblems([]); }}>{t('common.cancel')}</Button>
            <Button variant="primary" type="submit" disabled={saving}>{t('quality.save')}</Button>
          </div>
        </form>
      )}
    </section>
  );
}
