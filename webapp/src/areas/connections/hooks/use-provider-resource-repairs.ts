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
	listConnectionProviderRepairsOptions,
	listInstanceProviderRepairsOptions,
	releaseConnectionProviderRepairMutation,
	releaseOrphanProviderRepairMutation,
} from "@/api/@tanstack/react-query.gen";
import type { OffsetPageDtoProviderResourceRepair, ProviderResourceRepair } from "@/api/types.gen";
import type { ProviderResourceRepairsProps } from "@/areas/connections/admin/integrations/ProviderResourceRepairs";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface ConnectionScope {
	workspaceSlug: string;
	connectionId: number;
}

export function useInstanceProviderResourceRepairs() {
	const [page, setPage] = useState(0);
	const options = listInstanceProviderRepairsOptions({ query: { page, size: 25 } });
	const query = useQuery(options);
	return {
		...useRepairView({ kind: "instance" }, query, options.queryKey),
		page,
		onPageChange: setPage,
	};
}

export function useConnectionProviderResourceRepairs(scope: ConnectionScope) {
	const [page, setPage] = useState(0);
	const options = listConnectionProviderRepairsOptions({ path: scope, query: { page, size: 25 } });
	const query = useQuery(options);
	return {
		...useRepairView({ kind: "workspace", ...scope }, query, options.queryKey),
		page,
		onPageChange: setPage,
	};
}

function useRepairView(
	scope: { kind: "instance" } | ({ kind: "workspace" } & ConnectionScope),
	query: UseQueryResult<OffsetPageDtoProviderResourceRepair, unknown>,
	queryKey: QueryKey,
) {
	const client = useQueryClient();
	useQueryReadRefusal(queryKey, query.isError, query.error);
	const onSettled = async () => {
		await client.invalidateQueries({ queryKey });
	};
	const instanceRelease = useMutation({ ...releaseOrphanProviderRepairMutation(), onSettled });
	const connectionRelease = useMutation({
		...releaseConnectionProviderRepairMutation(),
		onSettled,
	});
	const onRelease = async (repair: ProviderResourceRepair) => {
		const body = { confirmedGone: true, identityHash: repair.identityHash };
		if (scope.kind === "instance") {
			await instanceRelease.mutateAsync({ path: { repairId: repair.id }, body });
		} else {
			await connectionRelease.mutateAsync({
				path: {
					workspaceSlug: scope.workspaceSlug,
					connectionId: scope.connectionId,
					repairId: repair.id,
				},
				body,
			});
		}
	};
	let state: ProviderResourceRepairsProps["state"];
	if (query.isError) {
		state = {
			status: "error",
			error: query.error,
			...readRetry(query),
		};
	} else if (query.isPending) {
		state = { status: "loading" };
	} else {
		state = { status: "ready", repairs: query.data.content };
	}
	return {
		state,
		onRelease,
		isReleasing: instanceRelease.isPending || connectionRelease.isPending,
		totalPages: query.data?.totalPages ?? 0,
	};
}
