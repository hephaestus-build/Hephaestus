import {
	type QueryKey,
	type UseQueryResult,
	useMutation,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useState } from "react";
import { readRetry } from "@/components/common/panel-state";

import {
	listConnectionProviderResourceCleanupsOptions,
	listConnectionProviderResourceCleanupsQueryKey,
	listInstanceProviderResourceCleanupsOptions,
	listInstanceProviderResourceCleanupsQueryKey,
	releaseConnectionProviderResourceCleanupMutation,
	releaseOrphanProviderResourceCleanupMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	OffsetPageDtoProviderResourceCleanup,
	ProviderResourceCleanup,
} from "@/api/types.gen";
import type { ProviderResourceCleanupsProps } from "@/areas/connections/admin/integrations/ProviderResourceCleanups";
import { useClampedPage } from "@/hooks/use-clamped-page";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface ConnectionScope {
	workspaceSlug: string;
	connectionId: number;
}

export function useInstanceProviderResourceCleanups() {
	const [page, setPage] = useState(0);
	const options = listInstanceProviderResourceCleanupsOptions({ query: { page, size: 25 } });
	return useCleanupView({
		scope: { kind: "instance" },
		query: useQuery(options),
		queryKey: options.queryKey,
		allPagesKey: listInstanceProviderResourceCleanupsQueryKey(),
		page,
		onPageChange: setPage,
	});
}

export function useConnectionProviderResourceCleanups(scope: ConnectionScope) {
	const [page, setPage] = useState(0);
	const options = listConnectionProviderResourceCleanupsOptions({
		path: scope,
		query: { page, size: 25 },
	});
	return useCleanupView({
		scope: { kind: "workspace", ...scope },
		query: useQuery(options),
		queryKey: options.queryKey,
		allPagesKey: listConnectionProviderResourceCleanupsQueryKey({ path: scope }),
		page,
		onPageChange: setPage,
	});
}

function useCleanupView({
	scope,
	query,
	queryKey,
	allPagesKey,
	page,
	onPageChange,
}: {
	scope: { kind: "instance" } | ({ kind: "workspace" } & ConnectionScope);
	query: UseQueryResult<OffsetPageDtoProviderResourceCleanup, unknown>;
	queryKey: QueryKey;
	allPagesKey: QueryKey;
	page: number;
	onPageChange: (page: number) => void;
}) {
	const client = useQueryClient();
	useQueryReadRefusal(queryKey, query.isError, query.error);
	useClampedPage(page, query.data?.totalPages, onPageChange);
	const onSettled = async () => {
		await client.invalidateQueries({ queryKey: allPagesKey });
	};
	const instanceRelease = useMutation({
		...releaseOrphanProviderResourceCleanupMutation(),
		onSettled,
	});
	const connectionRelease = useMutation({
		...releaseConnectionProviderResourceCleanupMutation(),
		onSettled,
	});
	const onRelease = async (cleanup: ProviderResourceCleanup) => {
		const body = { confirmedGone: true, identityHash: cleanup.identityHash };
		if (scope.kind === "instance") {
			await instanceRelease.mutateAsync({ path: { cleanupId: cleanup.id }, body });
		} else {
			await connectionRelease.mutateAsync({
				path: {
					workspaceSlug: scope.workspaceSlug,
					connectionId: scope.connectionId,
					cleanupId: cleanup.id,
				},
				body,
			});
		}
	};
	let state: ProviderResourceCleanupsProps["state"];
	if (query.isError) {
		state = {
			status: "error",
			error: query.error,
			...readRetry(query),
		};
	} else if (query.isPending || (page > 0 && page >= query.data.totalPages)) {
		// Until the list is back on its last page, an empty page is no sign that nothing waits.
		state = { status: "loading" };
	} else {
		state = { status: "ready", cleanups: query.data.content };
	}
	return {
		state,
		onRelease,
		isReleasing: instanceRelease.isPending || connectionRelease.isPending,
		page,
		totalPages: query.data?.totalPages ?? 0,
		onPageChange,
	};
}
