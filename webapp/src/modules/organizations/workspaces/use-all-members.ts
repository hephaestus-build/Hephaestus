import { useQueries, useQuery } from "@tanstack/react-query";

import { combineReadFailures } from "@/lib/panel-state";

import { membersOptions } from "./workspace-cache";

/** The server's largest page. */
const PAGE_SIZE = 100;

/** Every membership of the workspace, read page after page once `enabled`. */
export function useAllMembers(workspaceSlug: string, enabled: boolean) {
	const pageOf = (page: number) => ({
		...membersOptions(workspaceSlug, { page, size: PAGE_SIZE }),
		enabled,
	});
	const first = useQuery(pageOf(0));
	const later = useQueries({
		queries: Array.from({ length: Math.max(0, (first.data?.totalPages ?? 1) - 1) }, (_, index) =>
			pageOf(index + 1),
		),
	});
	const pages = [first, ...later];
	const failure = combineReadFailures(pages);
	if (failure !== undefined) {
		return failure;
	}
	if (pages.some((page) => page.data === undefined)) {
		return { status: "loading" as const };
	}
	return {
		status: "ready" as const,
		members: pages.flatMap((page) => page.data?.content ?? []),
	};
}
