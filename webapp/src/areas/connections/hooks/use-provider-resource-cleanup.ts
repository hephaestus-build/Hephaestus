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
	listInstanceProviderResourceCleanupsOptions,
	releaseConnectionProviderResourceCleanupMutation,
	releaseOrphanProviderResourceCleanupMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	OffsetPageDtoProviderResourceCleanup,
	ProviderResourceCleanup,
} from "@/api/types.gen";
import type { ProviderResourceCleanupsProps } from "@/areas/connections/admin/integrations/ProviderResourceCleanups";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface ConnectionScope {
	workspaceSlug: string;
	connectionId: number;
}

export function useInstanceProviderResourceCleanups() {
	const [page, setPage] = useState(0);
	const options = listInstanceProviderResourceCleanupsOptions({ query: { page, size: 25 } });
	const query = useQuery(options);
	return {
		...useCleanupView({ kind: "instance" }, query, options.queryKey),
		page,
		onPageChange: setPage,
	};
}

export function useConnectionProviderResourceCleanups(scope: ConnectionScope) {
	const [page, setPage] = useState(0);
	const options = listConnectionProviderResourceCleanupsOptions({
		path: scope,
		query: { page, size: 25 },
	});
	const query = useQuery(options);
	return {
		...useCleanupView({ kind: "workspace", ...scope }, query, options.queryKey),
		page,
		onPageChange: setPage,
	};
}

function useCleanupView(
	scope: { kind: "instance" } | ({ kind: "workspace" } & ConnectionScope),
	query: UseQueryResult<OffsetPageDtoProviderResourceCleanup, unknown>,
	queryKey: QueryKey,
) {
	const client = useQueryClient();
	useQueryReadRefusal(queryKey, query.isError, query.error);
	const onSettled = async () => {
		await client.invalidateQueries({ queryKey });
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
	} else if (query.isPending) {
		state = { status: "loading" };
	} else {
		state = { status: "ready", cleanups: query.data.content };
	}
	return {
		state,
		onRelease,
		isReleasing: instanceRelease.isPending || connectionRelease.isPending,
		totalPages: query.data?.totalPages ?? 0,
	};
}
