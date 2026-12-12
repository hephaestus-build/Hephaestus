import type { Query, QueryClient } from "@tanstack/react-query";

import { isRecord } from "@/lib/is-record";
import { queryOperationId } from "@/lib/query-operation-id";

/**
 * A cached read of one of `operationIds` in one workspace, whatever its query params. A public read
 * names the workspace `slug`, the others `workspaceSlug`.
 */
function isWorkspaceRead(workspaceSlug: string, operationIds: ReadonlySet<string>) {
	return ({ queryKey }: Pick<Query, "queryKey">) => {
		const id = queryOperationId(queryKey);
		const [key] = queryKey;
		return (
			id !== undefined &&
			operationIds.has(id) &&
			isRecord(key) &&
			isRecord(key.path) &&
			(key.path.workspaceSlug ?? key.path.slug) === workspaceSlug
		);
	};
}

/**
 * Marks stale every cached read of `operationIds` in one workspace, whatever its query params, and
 * no other workspace's. By operation rather than by key, because a change reaches lists whose
 * filters the caller cannot know.
 */
export async function invalidateWorkspaceReads(
	queryClient: QueryClient,
	workspaceSlug: string,
	operationIds: ReadonlySet<string>,
): Promise<void> {
	await queryClient.invalidateQueries({
		predicate: isWorkspaceRead(workspaceSlug, operationIds),
	});
}

/**
 * Drops what every cached read of `operationIds` in one workspace holds, and reads the shown ones
 * again, for data the reader may no longer see.
 */
export async function resetWorkspaceReads(
	queryClient: QueryClient,
	workspaceSlug: string,
	operationIds: ReadonlySet<string>,
): Promise<void> {
	await queryClient.resetQueries({ predicate: isWorkspaceRead(workspaceSlug, operationIds) });
}
