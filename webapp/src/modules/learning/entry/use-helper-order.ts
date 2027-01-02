import { useMutation } from "@tanstack/react-query";
import { useState } from "react";

import { setLearningHelpedByMutation } from "@/api/@tanstack/react-query.gen";
import type { ChangeKeysRequest, ManagedLearningEntry } from "@/api/types.gen";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { entryWriteKey } from "./use-entry-actions";
import { useLearningRefresh } from "./use-managed-entries";

/** The order of what helps with an entry, as the admin chose it, also before the server answers. */
export function useHelperOrder(workspaceSlug: string) {
	const { refresh, reportRefusal } = useLearningRefresh(workspaceSlug);
	// Beside the list and not in it: another write can read the list again before the server answers.
	const [orders, setOrders] = useState<ReadonlyMap<string, readonly string[]>>(new Map());
	const write = useMutation({
		...filedUnder(entryWriteKey(workspaceSlug), setLearningHelpedByMutation()),
		onSuccess: refresh,
		onError: reportRefusal("We could not save the order"),
		onMutate: ({ path: { key }, body: { to } }) =>
			setOrders((current) => new Map(current).set(key, to)),
		onSettled: (_data, _error, { path: { key } }) =>
			setOrders((current) => new Map([...current].filter(([of]) => of !== key))),
	});
	return {
		helpersOf: ({ key: of, helpedBy }: ManagedLearningEntry) =>
			orders.get(of)?.flatMap((by) => helpedBy.filter(({ key }) => key === by)) ?? helpedBy,
		onOrderHelpers: ({ key }: Pick<ManagedLearningEntry, "key">, body: ChangeKeysRequest) =>
			write.mutate({ path: { workspaceSlug, key }, body }),
	};
}
