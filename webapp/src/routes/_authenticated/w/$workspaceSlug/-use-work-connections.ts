import { getRouteApi } from "@tanstack/react-router";

import type { ProviderOrigin } from "@/api/types.gen";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { isVisibleReference } from "@/lib/item-reference";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/**
 * The connections whose work the reader sees, each once and by key: those of the workspace, and
 * those of work that the reader submitted. `undefined` while the workspace is not there.
 */
export function useWorkConnections(workspaceSlug: string): ProviderOrigin[] | undefined {
	const { grants } = Route.useRouteContext();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	if (workspace === undefined) {
		return undefined;
	}
	const origins = new Map(
		[...workspace.activitySources, ...workspace.workSources, ...grants].flatMap((source) =>
			isVisibleReference(source) ? [[source.origin.sourceKey, source.origin] as const] : [],
		),
	);
	return [...origins].sort(([a], [b]) => a.localeCompare(b)).map(([, origin]) => origin);
}
