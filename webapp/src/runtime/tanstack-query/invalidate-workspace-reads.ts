import { hashKey, type Query, type QueryClient, type QueryKey } from "@tanstack/react-query";

import { isRecord } from "@/lib/is-record";
import { queryOperationId } from "@/lib/query-operation-id";

/** Any query but the one under `keep`. */
function isOtherThan(keep: QueryKey | undefined) {
	const kept = keep === undefined ? undefined : hashKey(keep);
	return ({ queryHash }: Pick<Query, "queryHash">) => queryHash !== kept;
}

/**
 * A cached read of one of `operationIds` in one workspace, whatever its query params. A public read
 * names the workspace `slug`, the others `workspaceSlug`.
 */
function isWorkspaceRead(workspaceSlug: string, operationIds?: ReadonlySet<string>) {
	return ({ queryKey }: Pick<Query, "queryKey">) => {
		const id = queryOperationId(queryKey);
		const [key] = queryKey;
		return (
			id !== undefined &&
			(operationIds === undefined || operationIds.has(id)) &&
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

/** Stops every running read of `operationIds` in one workspace, so the next one is not joined to it. */
export async function cancelWorkspaceReads(
	queryClient: QueryClient,
	workspaceSlug: string,
	operationIds: ReadonlySet<string>,
): Promise<void> {
	await queryClient.cancelQueries({ predicate: isWorkspaceRead(workspaceSlug, operationIds) });
}

/**
 * Drops what every cached read of `operationIds` in one workspace holds, and reads the shown ones
 * again, for data the reader may no longer see. The read under `keep` stays as it is.
 */
export async function resetWorkspaceReads(
	queryClient: QueryClient,
	workspaceSlug: string,
	operationIds: ReadonlySet<string>,
	keep?: QueryKey,
): Promise<void> {
	const isRead = isWorkspaceRead(workspaceSlug, operationIds);
	const isOther = isOtherThan(keep);
	await queryClient.resetQueries({ predicate: (query) => isRead(query) && isOther(query) });
}

/**
 * Removes every cached read of `operationIds` in one workspace except the one under `keep`, and reads nothing again.
 * For data that ended while the page still shows it: the page turns those reads off with its next render, and until
 * then a read would only be refused.
 */
export function removeWorkspaceReads(
	queryClient: QueryClient,
	workspaceSlug: string,
	operationIds: ReadonlySet<string>,
	keep: QueryKey,
): void {
	const isRead = isWorkspaceRead(workspaceSlug, operationIds);
	const isOther = isOtherThan(keep);
	queryClient.removeQueries({ predicate: (query) => isRead(query) && isOther(query) });
}

/** A later grant for the same workspace must start without data from this visit. */
export function forgetWorkspace(queryClient: QueryClient, workspaceSlug: string) {
	queryClient.removeQueries({ predicate: isWorkspaceRead(workspaceSlug) });
}
