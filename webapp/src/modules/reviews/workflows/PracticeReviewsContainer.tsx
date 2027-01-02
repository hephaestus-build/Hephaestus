import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	changeWorkflowSettingMutation,
	checkWorkAgainstPracticeMutation,
	listWorkflowSettingsOptions,
} from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import {
	asksAbout,
	PracticeReviewsSection,
	type PracticeReviewsSectionProps,
	WORK_KINDS,
} from "./PracticeReviewsSection";

export function PracticeReviewsContainer({
	workspaceSlug,
	practiceKey,
	offFor,
}: {
	workspaceSlug: string;
	practiceKey: string;
	offFor: PracticeReviewsSectionProps["offFor"];
}) {
	const queryClient = useQueryClient();
	const workflowsOptions = listWorkflowSettingsOptions({ path: { workspaceSlug } });
	const workflows = useQuery(workflowsOptions);
	const saved = {
		onSettled: async () => queryClient.invalidateQueries({ queryKey: workflowsOptions.queryKey }),
		onError: (error: unknown) =>
			toast.error("We could not change the reviews", { description: problemDetailOf(error) }),
	};
	const check = useMutation({ ...checkWorkAgainstPracticeMutation(), ...saved });
	const change = useMutation({ ...changeWorkflowSettingMutation(), ...saved });

	return (
		<PracticeReviewsSection
			practiceKey={practiceKey}
			state={panelState(workflows, (all) => ({
				status: "ready" as const,
				workflows: all.filter((workflow) => asksAbout(workflow, practiceKey)),
			}))}
			offFor={offFor}
			pending={check.isPending || change.isPending}
			onCheck={(itemKind) => {
				const kind = WORK_KINDS.find((work) => work.itemKind === itemKind);
				if (!kind) {
					toast.error("This version of Hephaestus cannot review this kind of work.");
					return;
				}
				check.mutate({ path: { workspaceSlug, practiceKey }, body: { itemKind: kind.itemKind } });
			}}
			onTurn={({ key }, on) =>
				change.mutate({ path: { workspaceSlug, workflowKey: key }, body: { on } })
			}
		/>
	);
}
