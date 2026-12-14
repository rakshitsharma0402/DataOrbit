import type { PipelineVersion, Workspace } from '../../api/types.ts';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { navigate } from '../../router.ts';
import { useSession } from '../../session/context.ts';
import { DefinitionEditor } from './DefinitionEditor.tsx';
import { pipelineApi, pipelinePaths } from './pipelineFormat.ts';

/** A new pipeline from its first definition (specification 06): stored active when valid, or as a draft. */
export function NewPipelinePage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const toast = useToast();
  if (workspace.role === 'VIEWER') {
    return <p>{t('pipeline.viewerCannotCreate')}</p>;
  }
  return (
    <>
      <p>
        <Link href={pipelinePaths.list(workspace.workspaceId)}>{t('pipeline.backToList')}</Link>
      </p>
      <h1>{t('pipeline.new')}</h1>
      <DefinitionEditor
        workspaceId={workspace.workspaceId}
        saveLabel={t('pipeline.create')}
        onSave={async (format, definition, draft) => {
          const version = await api.post<PipelineVersion>(pipelineApi.pipelines(workspace.workspaceId), { format, definition, draft });
          toast.show(t('pipeline.created'));
          navigate(pipelinePaths.pipeline(workspace.workspaceId, version.pipelineId));
          return version;
        }}
      />
    </>
  );
}
