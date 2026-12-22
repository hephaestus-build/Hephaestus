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
	listConnectionProviderRemovalsOptions,
	listInstanceProviderRemovalsOptions,
	releaseConnectionProviderRemovalMutation,
	releaseOrphanProviderRemovalMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	OffsetPageDtoProviderResourceRemoval,
	ProviderResourceRemoval,
} from "@/api/types.gen";
import type { ProviderResourceRemovalsProps } from "@/areas/connections/admin/integrations/ProviderResourceRemovals";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface ConnectionScope {
	workspaceSlug: string;
	connectionId: number;
}

export function useInstanceProviderResourceRemovals() {
	const [page, setPage] = useState(0);
	const options = listInstanceProviderRemovalsOptions({ query: { page, size: 25 } });
	const query = useQuery(options);
	return {
		...useRemovalView({ kind: "instance" }, query, options.queryKey),
		page,
		onPageChange: setPage,
	};
}

export function useConnectionProviderResourceRemovals(scope: ConnectionScope) {
	const [page, setPage] = useState(0);
	const options = listConnectionProviderRemovalsOptions({ path: scope, query: { page, size: 25 } });
	const query = useQuery(options);
	return {
		...useRemovalView({ kind: "workspace", ...scope }, query, options.queryKey),
		page,
		onPageChange: setPage,
	};
}

function useRemovalView(
	scope: { kind: "instance" } | ({ kind: "workspace" } & ConnectionScope),
	query: UseQueryResult<OffsetPageDtoProviderResourceRemoval, unknown>,
	queryKey: QueryKey,
) {
	const client = useQueryClient();
	useQueryReadRefusal(queryKey, query.isError, query.error);
	const onSettled = async () => {
		await client.invalidateQueries({ queryKey });
	};
	const instanceRelease = useMutation({ ...releaseOrphanProviderRemovalMutation(), onSettled });
	const connectionRelease = useMutation({
		...releaseConnectionProviderRemovalMutation(),
		onSettled,
	});
	const onRelease = async (removal: ProviderResourceRemoval) => {
		const body = { confirmedGone: true, identityHash: removal.identityHash };
		if (scope.kind === "instance") {
			await instanceRelease.mutateAsync({ path: { removalId: removal.id }, body });
		} else {
			await connectionRelease.mutateAsync({
				path: {
					workspaceSlug: scope.workspaceSlug,
					connectionId: scope.connectionId,
					removalId: removal.id,
				},
				body,
			});
		}
	};
	let state: ProviderResourceRemovalsProps["state"];
	if (query.isError) {
		state = {
			status: "error",
			error: query.error,
			...readRetry(query),
		};
	} else if (query.isPending) {
		state = { status: "loading" };
	} else {
		state = { status: "ready", removals: query.data.content };
	}
	return {
		state,
		onRelease,
		isReleasing: instanceRelease.isPending || connectionRelease.isPending,
		totalPages: query.data?.totalPages ?? 0,
	};
}
