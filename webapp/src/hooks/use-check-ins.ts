import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { readRetry } from "@/components/common/panel-state";

import type { CheckIn, CreateCheckInRequest } from "@tumaet/hephaestus-sdk/generated/types.gen";
import {
	createCheckInMutation,
	getPersonalGoalOptions,
	getPersonalGoalQueryKey,
	listCheckInsOptions,
	listCheckInsQueryKey,
	updateCheckInMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import type { CheckInProblem, CheckInsSectionState } from "@/components/our-work/CheckInsSection";
import { browserTimeZone, TIME_ZONES } from "@/lib/dates";
import { problemLabelCodeOf, problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";

const WEEKDAYS = [
	"MONDAY",
	"TUESDAY",
	"WEDNESDAY",
	"THURSDAY",
	"FRIDAY",
	"SATURDAY",
	"SUNDAY",
] as const satisfies readonly CheckIn["weekday"][];

/** The section keeps a day this release does not know; the server takes only the seven. */
function weekdayOf(value: string): CheckIn["weekday"] | undefined {
	return WEEKDAYS.find((day) => day === value);
}

const REFUSALS: Partial<Record<string, CheckInProblem>> = {
	"check-in.rejected.stale-revision": { kind: "stale" },
	"check-in.rejected.stopped": { kind: "stopped" },
	"check-in.rejected.no-goal": { kind: "no-goal" },
};

/** A refusal the section names, by its `label.code` or the uniform 404; any other failure is `failed`. */
function problemOf(error: unknown): CheckInProblem {
	if (problemStatusOf(error) === 404) {
		return { kind: "unavailable" };
	}
	const code = problemLabelCodeOf(error);
	return (code === undefined ? undefined : REFUSALS[code]) ?? { kind: "failed", error };
}

export type NewCheckIn = Omit<CreateCheckInRequest, "requestId">;

/**
 * Agrees a new check-in. The promise rejects with the server's problem. A created check-in joins the
 * cached list at once, and a `no-goal` refusal reads the goal again.
 */
export function useCreateCheckIn() {
	const queryClient = useQueryClient();
	// One create keeps its request id until it succeeds: a retry after a lost answer returns the first
	// check-in instead of adding a second one.
	const requestId = useRef<string>(undefined);
	const mutation = useMutation({
		...createCheckInMutation(),
		onSuccess: (created) => {
			requestId.current = undefined;
			const key = listCheckInsQueryKey();
			// A list that was never read is read whole, not seeded with one check-in as if complete.
			if (queryClient.getQueryData(key) === undefined) {
				void queryClient.invalidateQueries({ queryKey: key });
				return;
			}
			queryClient.setQueryData<CheckIn[]>(key, (old = []) => [
				created,
				...old.filter(({ id }) => id !== created.id),
			]);
		},
		onError: (error) => {
			if (problemLabelCodeOf(error) === "check-in.rejected.no-goal") {
				void queryClient.invalidateQueries({ queryKey: getPersonalGoalQueryKey() });
			}
		},
	});
	return {
		create: async (draft: NewCheckIn) => {
			const id = requestId.current ?? crypto.randomUUID();
			requestId.current = id;
			return mutation.mutateAsync({ body: { ...draft, requestId: id } });
		},
		creating: mutation.isPending,
	};
}

/**
 * The person's check-ins with create, Pause, Resume, Stop and a schedule edit. A refusal reads the
 * list again, so the section shows the check-in as it is now beside the reason.
 */
export function useCheckIns(): CheckInsSectionState {
	const queryClient = useQueryClient();
	const listKey = listCheckInsQueryKey();
	const list = useQuery(listCheckInsOptions());
	const goal = useQuery(getPersonalGoalOptions());
	const [problem, setProblem] = useState<CheckInProblem>();
	const { create, creating } = useCreateCheckIn();
	const createOne = async (draft: NewCheckIn) => {
		setProblem(undefined);
		try {
			await create(draft);
		} catch (error) {
			setProblem(problemOf(error));
		}
	};
	const update = useMutation({
		...updateCheckInMutation(),
		onMutate: () => setProblem(undefined),
		onSuccess: (updated) =>
			queryClient.setQueryData<CheckIn[]>(listKey, (old = []) =>
				old.map((shown) => (shown.id === updated.id ? updated : shown)),
			),
		onError: (error) => {
			const next = problemOf(error);
			setProblem(next);
			if (next.kind !== "failed") {
				void queryClient.invalidateQueries({ queryKey: listKey });
			}
		},
	});

	if (list.isPending) {
		return { status: "loading" };
	}
	if (list.isError) {
		return {
			status: "error",
			error: list.error,
			...readRetry(list),
		};
	}
	let pendingId: string | undefined;
	if (creating) {
		pendingId = "new";
	} else if (update.isPending) {
		pendingId = update.variables.path.checkInId;
	}
	return {
		status: "ready",
		checkIns: list.data,
		pendingId,
		problem,
		hasGoal: hasText(goal.data?.words),
		defaultTimeZone: browserTimeZone(),
		zones: TIME_ZONES,
		onCreate: ({ weekday, ...draft }) => {
			const day = weekdayOf(weekday);
			// A new check-in's form offers only the seven days.
			if (day === undefined) {
				return;
			}
			void createOne({ ...draft, weekday: day });
		},
		onChangeState: (checkIn, state) =>
			update.mutate({
				path: { checkInId: checkIn.id },
				body: { state, revision: checkIn.revision },
			}),
		onEditSchedule: (checkIn, { weekday, ...schedule }) =>
			update.mutate({
				path: { checkInId: checkIn.id },
				// Only an active or a paused check-in has an editor. A day left out keeps its value.
				body: {
					...schedule,
					weekday: weekdayOf(weekday),
					state: checkIn.state === "PAUSED" ? "PAUSED" : "ACTIVE",
					revision: checkIn.revision,
				},
			}),
	};
}
