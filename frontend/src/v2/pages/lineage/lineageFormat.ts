import { catalogPaths } from '../catalog/catalogFormat.ts';

/** The /api/v2 paths of lineage. */
export const lineageApi = {
  version: (workspaceId: string, assetId: string, versionNumber: number) =>
    `/api/v2/workspaces/${workspaceId}/assets/${assetId}/versions/${String(versionNumber)}/lineage`,
  job: (workspaceId: string, jobId: string) => `/api/v2/workspaces/${workspaceId}/jobs/${jobId}/lineage`,
};

/** The page address of a version's lineage. */
export function lineagePath(workspaceId: string, assetId: string, versionNumber: number): string {
  return `${catalogPaths.version(workspaceId, assetId, versionNumber)}/lineage`;
}
