import { useCallback, useEffect, useState } from 'react';

import { ApiError } from '../../api/client.ts';
import type { ListBody, QualityReport, VersionProfile } from '../../api/types.ts';
import { DataTable } from '../../components/DataTable.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { t } from '../../i18n/messages.ts';
import { useSession } from '../../session/context.ts';
import { formatDate } from '../catalog/catalogFormat.ts';
import { outcomeTone } from '../ingestion/ingestionFormat.ts';
import { describeRule, qualityApi } from './qualityFormat.ts';

/**
 * The quality of one version (specification 09, Quality): its newest report with each rule's
 * status, failing count and first failing lines, and its basic profile per column.
 */
export function VersionQualitySection({ workspaceId, assetId, versionNumber }: { workspaceId: string; assetId: string; versionNumber: number }) {
  const { api } = useSession();
  const [reports, setReports] = useState<QualityReport[] | null>(null);
  const [profile, setProfile] = useState<VersionProfile | 'none' | null>(null);
  const [error, setError] = useState<unknown>(null);

  const load = useCallback(() => {
    api
      .get<ListBody<QualityReport>>(qualityApi.reports(workspaceId, assetId, versionNumber))
      .then((body) => { setReports(body.items); })
      .catch((failure: unknown) => { setError(failure); });
    api
      .get<VersionProfile>(qualityApi.profile(workspaceId, assetId, versionNumber))
      .then(setProfile)
      .catch((failure: unknown) => {
        if (failure instanceof ApiError && failure.status === 404) {
          setProfile('none');
        } else {
          setError(failure);
        }
      });
  }, [api, workspaceId, assetId, versionNumber]);
  useEffect(load, [load]);

  const report = reports?.[0] ?? null;
  return (
    <section aria-labelledby="version-quality">
      <h2 id="version-quality">{t('quality.title')}</h2>
      {error !== null && <ErrorMessage error={error} />}
      <h3>{t('quality.report')}</h3>
      {reports === null && error === null && <Skeleton lines={2} />}
      {reports !== null && report === null && <EmptyState title={t('quality.noReport')} />}
      {report !== null && (
        <>
          <p>
            {t('quality.outcome')}: <StatusBadge tone={outcomeTone(report.outcome)} label={t(`outcome.${report.outcome}`)} />{' '}
            {report.ruleSetRevision === null
              ? t('quality.evaluatedNoRules', { date: formatDate(report.evaluatedAt) })
              : t('quality.evaluated', { date: formatDate(report.evaluatedAt), revision: report.ruleSetRevision })}
          </p>
          {report.results.length > 0 && (
            <DataTable
              caption={t('quality.report')}
              rows={report.results}
              rowKey={(result) => result.rule.ruleId ?? describeRule(result.rule)}
              empty={<EmptyState title={t('quality.noRules')} />}
              columns={[
                { key: 'rule', header: t('quality.ruleColumn'), render: (result) => describeRule(result.rule) },
                {
                  key: 'status',
                  header: t('quality.status'),
                  render: (result) => (
                    <>
                      <StatusBadge tone={outcomeTone(result.status)} label={t(`outcome.${result.status}`)} />
                      {typeof result.metrics.reason === 'string' && (
                        <> {t('quality.reason', { reason: result.metrics.reason })}</>
                      )}
                    </>
                  ),
                },
                { key: 'failing', header: t('quality.failing'), numeric: true, render: (result) => result.failingCount.toLocaleString() },
                {
                  key: 'lines',
                  header: t('quality.failingLines'),
                  render: (result) => (result.failingLines.length === 0 ? '-' : result.failingLines.join(', ')),
                },
              ]}
            />
          )}
        </>
      )}
      <h3>{t('quality.profile')}</h3>
      {profile === null && error === null && <Skeleton lines={2} />}
      {profile === 'none' && <EmptyState title={t('quality.noProfile')} />}
      {profile !== null && profile !== 'none' && (
        <>
          <p>{t('quality.rows', { count: profile.rowCount.toLocaleString() })}</p>
          <DataTable
            caption={t('quality.profile')}
            rows={profile.columns}
            rowKey={(column) => column.name}
            empty={<EmptyState title={t('quality.noProfile')} />}
            columns={[
              { key: 'name', header: t('version.field'), render: (column) => column.name },
              { key: 'empty', header: t('quality.empty'), numeric: true, render: (column) => column.emptyCount.toLocaleString() },
              { key: 'numeric', header: t('quality.numeric'), render: (column) => t(column.numeric ? 'quality.numericYes' : 'quality.numericNo') },
              { key: 'min', header: t('quality.minimum'), render: (column) => column.minimum ?? '-' },
              { key: 'max', header: t('quality.maximum'), render: (column) => column.maximum ?? '-' },
            ]}
          />
        </>
      )}
    </section>
  );
}
