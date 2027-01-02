import {
	type Mutation,
	useMutation,
	useMutationState,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useEffect, useRef, useState } from "react";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import {
	leaveMentoringPlanContactMutation,
	listOwnMentoringPlansOptions,
	listOwnMentoringPlansQueryKey,
	setOwnMilestoneMutation,
} from "@/api/@tanstack/react-query.gen";
import type { OwnMentoringPlan, SetOwnMilestoneRequest } from "@/api/types.gen";
import { MoveMilestoneDialog } from "@/areas/mentoring/plans/MoveMilestoneDialog";
import { dateText, milestonesOf, type PersonalMilestone } from "@/areas/mentoring/plans/own-plan";
import {
	OwnMentoringPlansPage,
	type OwnMentoringPlansPageProps,
	type OwnMilestoneChange,
} from "@/areas/mentoring/plans/OwnMentoringPlansPage";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring-plans")({
	head: pageHead(PAGE_LABELS["your-mentoring-plans"]),
	remountDeps: ({ params }) => params,
	component: OwnMentoringPlansRoute,
});

type MilestonePath = Pick<OwnMilestoneChange, "planId" | "milestone">;

/** Only this page files mutations under its key, so these are the variables the cache holds for it. */
interface MilestoneWrite {
	path: MilestonePath & { workspaceSlug: string };
	body: SetOwnMilestoneRequest;
}

const isSame = (one: MilestonePath | null, other: MilestonePath) =>
	one?.planId === other.planId && one.milestone === other.milestone;

/** The plan ended, or its newest version has another set of milestones. */
const isGone = (error: unknown) => problemStatusOf(error) === 404;

function milestoneIn(
	plans: readonly OwnMentoringPlan[] | undefined,
	{ planId, milestone }: MilestonePath,
): PersonalMilestone | undefined {
	const own = plans?.find(({ id }) => id === planId);
	return own && milestonesOf(own).find((candidate) => candidate.milestone === milestone);
}

/** What holds for a milestone after a change, for the toast. */
function outcomeText({ name, status, date }: PersonalMilestone): string {
	return {
		OPEN: `“${name}” is planned for ${dateText(date)}`,
		DONE: `“${name}” is done`,
		LEFT_OUT: `“${name}” is left out`,
	}[status];
}

function OwnMentoringPlansRoute() {
	const { workspaceSlug } = Route.useParams();
	const queryClient = useQueryClient();
	const [moving, setMoving] = useState<MilestonePath | null>(null);
	const openMove = useRef<MilestonePath>(null);
	useEffect(() => {
		openMove.current = moving;
		return () => {
			openMove.current = null;
		};
	}, [moving]);
	const undoToast = useRef<string>(undefined);

	const plansKey = listOwnMentoringPlansQueryKey({ path: { workspaceSlug } });
	const plans = useQuery(listOwnMentoringPlansOptions({ path: { workspaceSlug } }));
	const shown = () => queryClient.getQueryData<OwnMentoringPlan[]>(plansKey);

	const writeOf = ({
		planId,
		milestone,
		status,
		daysLater,
	}: OwnMilestoneChange): MilestoneWrite => ({
		path: { workspaceSlug, planId, milestone },
		body: { status, daysLater },
	});
	const writeKey = ["own-milestones", workspaceSlug];
	const save = {
		...filedUnder(writeKey, setOwnMilestoneMutation()),
		// One write at a time, so the answer to the last press is the one that stays.
		scope: { id: writeKey.join(":") },
		onSuccess: async (changed: OwnMentoringPlan, { path }: MilestoneWrite): Promise<void> => {
			const before = milestoneIn(shown(), path);
			// A read that started before this answer would put the old plan back.
			await queryClient.cancelQueries({ queryKey: plansKey });
			queryClient.setQueryData<OwnMentoringPlan[]>(plansKey, (current) =>
				current?.map((own) => (own.id === changed.id ? changed : own)),
			);
			// The read that stopped can have been the answer to something else, such as a name taken off.
			void queryClient.invalidateQueries({ queryKey: plansKey });
			const after = milestoneIn([changed], path);
			if (after === undefined) {
				return;
			}
			// An older Undo would put back more than the change that it names.
			if (undoToast.current !== undefined) {
				toast.dismiss(undoToast.current);
			}
			undoToast.current = toast.success(outcomeText(after), {
				// The day of a milestone that was done is gone, and Undo would put today in its place.
				action:
					before && before.status !== "DONE"
						? {
								label: "Undo",
								onAction: () => change.mutate(writeOf({ ...path, ...before })),
							}
						: undefined,
			});
		},
	};
	const reportRefusal = (error: unknown) => {
		if (isGone(error)) {
			void queryClient.invalidateQueries({ queryKey: plansKey });
		}
		toast.error("We could not save your change", { description: problemDetailOf(error) });
	};
	const change = useMutation({ ...save, onError: reportRefusal });
	const move = useMutation({
		...save,
		onSuccess: async (changed, variables) => {
			await save.onSuccess(changed, variables);
			// By now, the dialog can be closed, or open for another milestone.
			setMoving((current) => (isSame(current, variables.path) ? null : current));
		},
		onError: (error, { path }) => {
			// The dialog of this milestone says why, and the person can try again there.
			if (isSame(openMove.current, path) && !isGone(error)) {
				return;
			}
			setMoving((current) => (isSame(current, path) ? null : current));
			reportRefusal(error);
		},
	});
	const leaveContact = useMutation({
		...leaveMentoringPlanContactMutation(),
		onSuccess: async () => {
			await queryClient.invalidateQueries({ queryKey: plansKey });
			toast.success("Your name is off the plan");
		},
		onError: (error) =>
			toast.error("We could not take your name off", { description: problemDetailOf(error) }),
	});

	const pendingWrites = useMutationState<
		MilestoneWrite | undefined,
		Mutation<unknown, Error, MilestoneWrite>
	>({
		filters: { mutationKey: writeKey, status: "pending" },
		select: ({ state: { variables } }) => variables,
	});
	const movingMilestone = moving === null ? undefined : milestoneIn(plans.data, moving);

	const state: OwnMentoringPlansPageProps["state"] =
		// A failed read in the background keeps the plans that the page shows.
		plans.data === undefined
			? panelState(plans, () => ({ status: "loading" as const }))
			: {
					status: "ready",
					plans: plans.data,
					pendingChanges: pendingWrites.flatMap((write) =>
						write === undefined ? [] : [{ ...write.path, ...write.body }],
					),
					pendingContactPlan: leaveContact.isPending
						? leaveContact.variables.path.planId
						: undefined,
					onChange: (next) => change.mutate(writeOf(next)),
					onMove: (planId, milestone) => {
						move.reset();
						setMoving({ planId, milestone });
					},
					onLeaveContact: (planId) => leaveContact.mutate({ path: { workspaceSlug, planId } }),
				};

	return (
		<>
			<OwnMentoringPlansPage state={state} />
			<MoveMilestoneDialog
				milestone={movingMilestone ?? null}
				pending={move.isPending}
				error={move.error}
				onSave={(daysLater) => {
					if (moving !== null) {
						move.mutate(writeOf({ ...moving, status: "OPEN", daysLater }));
					}
				}}
				onClose={() => setMoving(null)}
			/>
		</>
	);
}
