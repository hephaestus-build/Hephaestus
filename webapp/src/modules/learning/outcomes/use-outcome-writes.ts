import { useMutation } from "@tanstack/react-query";

import {
	setCompetencyOrderMutation,
	updateCompetencyLookMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ManagedLearningEntry } from "@/api/types.gen";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { entryWriteKey } from "@/modules/learning/entry/use-entry-actions";
import { useHelperOrder } from "@/modules/learning/entry/use-helper-order";
import { useLearningRefresh } from "@/modules/learning/entry/use-managed-entries";
import type { LearningOutcomesManagePageProps } from "./LearningOutcomesManagePage";

/** The orders and the marks of the competencies. */
export function useOutcomeWrites(workspaceSlug: string): Pick<
	LearningOutcomesManagePageProps,
	"orderPending" | "onOrderCompetencies" | "onOrderHelpers" | "onSetLook"
> & {
	/** The entries in the order that the admin chose, also before the server answers. */
	inChosenOrder: (entries: readonly ManagedLearningEntry[]) => readonly ManagedLearningEntry[];
} {
	const path = { workspaceSlug };
	const { refresh, reportRefusal } = useLearningRefresh(workspaceSlug);
	const competencies = useMutation({
		...setCompetencyOrderMutation(),
		onSuccess: refresh,
		onError: reportRefusal("We could not save the order"),
	});
	const { helpersOf, onOrderHelpers } = useHelperOrder(workspaceSlug);
	const look = useMutation({
		...filedUnder(entryWriteKey(workspaceSlug), updateCompetencyLookMutation()),
		onSuccess: refresh,
		onError: reportRefusal("We could not change the mark"),
	});
	const competencyOrder = competencies.isPending ? competencies.variables.body.to : [];
	const inChosenOrder = (entry: ManagedLearningEntry): ManagedLearningEntry => {
		const position = competencyOrder.indexOf(entry.key);
		return {
			...entry,
			...(position !== -1 && { position }),
			helpedBy: helpersOf(entry),
		};
	};
	return {
		inChosenOrder: (entries) => entries.map(inChosenOrder),
		orderPending: competencies.isPending,
		onOrderCompetencies: (body) => competencies.mutate({ path, body }),
		onOrderHelpers,
		onSetLook: ({ key, icon, color }, change) =>
			look.mutate({
				path: { workspaceSlug, key },
				body: { icon: change.icon ?? icon, color: change.color ?? color },
			}),
	};
}
