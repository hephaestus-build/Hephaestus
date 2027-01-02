import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	createProgramMutation,
	getProgramQueryKey,
	listProgramsOptions,
	listProgramsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { browserTimeZone, TIME_ZONES } from "@/lib/dates";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import type { ProgramsPageProps } from "./ProgramsPage";

/** A browser can report a zone that the page does not offer, such as an old name of one. */
function startingTimeZone(): string {
	const zone = browserTimeZone();
	return TIME_ZONES.includes(zone) ? zone : "UTC";
}

/** Every program of a workspace for its admins. `onCreated` opens a new one. */
export function usePrograms(
	workspaceSlug: string,
	onCreated: (programId: string) => Promise<void>,
): Omit<ProgramsPageProps, "workspaceSlug"> {
	const path = { workspaceSlug };
	const queryClient = useQueryClient();
	const programs = useQuery(listProgramsOptions({ path }));
	const create = useMutation({
		...createProgramMutation(),
		onSuccess: async (program) => {
			queryClient.setQueryData(
				getProgramQueryKey({ path: { workspaceSlug, programId: program.id } }),
				program,
			);
			void queryClient.invalidateQueries({ queryKey: listProgramsQueryKey({ path }) });
			await onCreated(program.id);
		},
		onError: (error) =>
			toast.error("We could not create the program", { description: problemDetailOf(error) }),
	});
	return {
		state: panelState(programs, (data) => ({ status: "ready" as const, programs: data })),
		creating: create.isPending,
		onCreate: (name) =>
			create.mutate({
				path,
				body: { draft: { name, timeZone: startingTimeZone(), steps: [], moments: [] } },
			}),
	};
}
