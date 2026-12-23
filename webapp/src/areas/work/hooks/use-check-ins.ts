import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { readRetry } from "@/components/common/panel-state";

import {
	listCheckInsOptions,
	listCheckInsQueryKey,
	updateCheckInMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CheckIn } from "@/api/types.gen";
import type { CheckInProblem, CheckInsSectionState } from "@/areas/work/our-work/CheckInsSection";
import { TIME_ZONES } from "@/lib/dates";
import { problemLabelCodeOf, problemStatusOf } from "@/lib/problem-detail";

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
};

/** A refusal the section names, by its `label.code` or the uniform 404; any other failure is `failed`. */
function problemOf(error: unknown): CheckInProblem {
	if (problemStatusOf(error) === 404) {
		return { kind: "unavailable" };
	}
	const code = problemLabelCodeOf(error);
	return (code === undefined ? undefined : REFUSALS[code]) ?? { kind: "failed", error };
}

/**
 * The person's saved check-ins with Pause, Resume, Stop and a schedule edit. A refusal reads the
 * list again, so the section shows the check-in as it is now beside the reason.
 */
export function useCheckIns(): CheckInsSectionState {
	const queryClient = useQueryClient();
	const listKey = listCheckInsQueryKey();
	const list = useQuery(listCheckInsOptions());
	const [problem, setProblem] = useState<CheckInProblem>();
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
	return {
		status: "ready",
		checkIns: list.data,
		pendingId: update.isPending ? update.variables.path.checkInId : undefined,
		problem,
		zones: TIME_ZONES,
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
