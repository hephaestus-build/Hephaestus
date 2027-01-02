import {
	type Mutation,
	useMutation,
	useMutationState,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";

import {
	leaveProgramContactMutation,
	listOwnProgramsOptions,
	listOwnProgramsQueryKey,
	setOwnStepMutation,
} from "@/api/@tanstack/react-query.gen";
import type { OwnProgram, SetOwnStepRequest } from "@/api/types.gen";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import type { MoveStepDialogProps } from "./MoveStepDialog";
import { dateText, type PersonalStep, stateOf, stepsOf } from "./own-program";
import type { OwnProgramsPageProps, OwnStepChange } from "./OwnProgramsPage";

type StepPath = Pick<OwnStepChange, "programId" | "step">;

/** Only this page files mutations under its key, so these are the variables the cache holds for it. */
interface StepWrite {
	path: StepPath & { workspaceSlug: string };
	body: SetOwnStepRequest;
}

const isSame = (one: StepPath | null, other: StepPath) =>
	one?.programId === other.programId && one.step === other.step;

/** The program ended, or its newest version has another set of steps. */
const isGone = (error: unknown) => problemStatusOf(error) === 404;

function stepIn(
	programs: readonly OwnProgram[] | undefined,
	{ programId, step }: StepPath,
): PersonalStep | undefined {
	const own = programs?.find(({ id }) => id === programId);
	return own && stepsOf(own).find((candidate) => candidate.step === step);
}

/** What holds for a step after a change, for the toast. */
function outcomeText(before: PersonalStep | undefined, step: PersonalStep): string {
	return {
		OPEN:
			before?.leftOut === true
				? `“${step.name}” is back`
				: `“${step.name}” is due ${dateText(step.dueOn)}`,
		DONE: `“${step.name}” is done`,
		LEFT_OUT: `“${step.name}” is left out`,
	}[stateOf(step)];
}

/** The person's own programs in a workspace, with everything that they can say about a step. */
export function useOwnPrograms(workspaceSlug: string): {
	page: OwnProgramsPageProps["state"];
	dialog: MoveStepDialogProps;
} {
	const queryClient = useQueryClient();
	const [moving, setMoving] = useState<StepPath | null>(null);
	const openMove = useRef<StepPath>(null);
	useEffect(() => {
		openMove.current = moving;
		return () => {
			openMove.current = null;
		};
	}, [moving]);
	const undoToast = useRef<string>(undefined);

	const programsKey = listOwnProgramsQueryKey({ path: { workspaceSlug } });
	const programs = useQuery(listOwnProgramsOptions({ path: { workspaceSlug } }));
	const shown = () => queryClient.getQueryData<OwnProgram[]>(programsKey);

	const writeOf = ({ programId, step, status, leftOut, daysLater }: OwnStepChange): StepWrite => ({
		path: { workspaceSlug, programId, step },
		body: { status, leftOut, daysLater },
	});
	const writeKey = ["own-steps", workspaceSlug];
	const save = {
		...filedUnder(writeKey, setOwnStepMutation()),
		// One write at a time, so the answer to the last press is the one that stays.
		scope: { id: writeKey.join(":") },
		onSuccess: async (changed: OwnProgram, { path }: StepWrite): Promise<void> => {
			const before = stepIn(shown(), path);
			// A read that started before this answer would put the old program back.
			await queryClient.cancelQueries({ queryKey: programsKey });
			queryClient.setQueryData<OwnProgram[]>(programsKey, (current) =>
				current?.map((own) => (own.id === changed.id ? changed : own)),
			);
			// The read that stopped can have been the answer to something else, such as a name taken off.
			void queryClient.invalidateQueries({ queryKey: programsKey });
			const after = stepIn([changed], path);
			if (after === undefined) {
				return;
			}
			// An older Undo would put back more than the change that it names.
			if (undoToast.current !== undefined) {
				toast.dismiss(undoToast.current);
			}
			undoToast.current = toast.success(outcomeText(before, after), {
				// The day of a step that was done is gone, and Undo would put today in its place.
				action:
					before && (before.status === after.status || before.status !== "DONE")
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
			void queryClient.invalidateQueries({ queryKey: programsKey });
		}
		toast.error("We could not save your change", { description: problemDetailOf(error) });
	};
	const change = useMutation({ ...save, onError: reportRefusal });
	const move = useMutation({
		...save,
		onSuccess: async (changed, variables) => {
			await save.onSuccess(changed, variables);
			// By now, the dialog can be closed, or open for another step.
			setMoving((current) => (isSame(current, variables.path) ? null : current));
		},
		onError: (error, { path }) => {
			// The dialog of this step says why, and the person can try again there.
			if (isSame(openMove.current, path) && !isGone(error)) {
				return;
			}
			setMoving((current) => (isSame(current, path) ? null : current));
			reportRefusal(error);
		},
	});
	const leaveContact = useMutation({
		...leaveProgramContactMutation(),
		onSuccess: async () => {
			await queryClient.invalidateQueries({ queryKey: programsKey });
			toast.success("Your name is off the program");
		},
		onError: (error) =>
			toast.error("We could not take your name off", { description: problemDetailOf(error) }),
	});

	const pendingWrites = useMutationState<
		StepWrite | undefined,
		Mutation<unknown, Error, StepWrite>
	>({
		filters: { mutationKey: writeKey, status: "pending" },
		select: ({ state: { variables } }) => variables,
	});
	const movingStep = moving === null ? undefined : stepIn(programs.data, moving);

	const page: OwnProgramsPageProps["state"] =
		// A failed read in the background keeps the programs that the page shows.
		programs.data === undefined
			? panelState(programs, () => ({ status: "loading" as const }))
			: {
					status: "ready",
					programs: programs.data,
					pendingChanges: pendingWrites.flatMap((write) =>
						write === undefined ? [] : [{ ...write.path, ...write.body }],
					),
					pendingContactProgram: leaveContact.isPending
						? leaveContact.variables.path.programId
						: undefined,
					onChange: (next) => change.mutate(writeOf(next)),
					onMove: (programId, step) => {
						move.reset();
						setMoving({ programId, step });
					},
					onLeaveContact: (programId) =>
						leaveContact.mutate({ path: { workspaceSlug, programId } }),
				};

	return {
		page,
		dialog: {
			step: movingStep ?? null,
			pending: move.isPending,
			error: move.error,
			onSave: (daysLater) => {
				if (moving !== null) {
					move.mutate(writeOf({ ...moving, status: "OPEN", leftOut: false, daysLater }));
				}
			},
			onClose: () => setMoving(null),
		},
	};
}
