import type { ProviderOrigin } from "@/api/types.gen";
import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";

/**
 * The connections of the workspace whose work the reader sees, each once and by key. `undefined`
 * while the workspace is not there.
 */
export function useWorkConnections(workspaceSlug: string): ProviderOrigin[] | undefined {
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	if (workspace === undefined) {
		return undefined;
	}
	const origins = new Map(
		[...workspace.activitySources, ...workspace.workSources].flatMap((source) =>
			isVisibleReference(source) ? [[source.origin.sourceKey, source.origin] as const] : [],
		),
	);
	return [...origins].sort(([a], [b]) => a.localeCompare(b)).map(([, origin]) => origin);
}
