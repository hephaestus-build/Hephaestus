import { queryOptions, useQuery, useQueryClient, type UseQueryResult } from "@tanstack/react-query";

import { getProgramQueryKey, previewProgramQueryKey } from "@/api/@tanstack/react-query.gen";
import { previewProgram } from "@/api/sdk.gen";
import type { Program } from "@/api/types.gen";
import { panelState, readRetry } from "@/lib/panel-state";
import type { ProgramTimelinesState } from "./ProgramTimelines";

export interface ProgramPath {
	workspaceSlug: string;
	programId: string;
}

/**
 * The preview of one revision of the draft. The server previews the draft that it holds now, so an answer
 * for another revision means that the program on the page is old: the page then reads the program again.
 */
export function useProgramPreview(
	path: ProgramPath,
	program: Program | undefined,
	read: UseQueryResult<Program, unknown>,
): ProgramTimelinesState {
	const queryClient = useQueryClient();
	const revision = program?.revision;
	const problems = program !== undefined && program.problems.length > 0;
	const preview = useQuery(
		queryOptions({
			// oxlint-disable-next-line hephaestus/no-manual-query-key -- The generated key, with the revision that the answer has to match.
			queryKey: [...previewProgramQueryKey({ path }), revision],
			queryFn: async ({ signal }) => {
				const { data } = await previewProgram({ path, signal, throwOnError: true });
				if (data.revision !== revision) {
					void queryClient.invalidateQueries({ queryKey: getProgramQueryKey({ path }) });
				}
				return data;
			},
			enabled: program !== undefined && !problems,
		}),
	);
	if (problems) {
		return { status: "problems" };
	}
	// The preview waits for a newer program, and the read of that program failed.
	if (read.isError && preview.data !== undefined && preview.data.revision !== revision) {
		return { status: "error", error: read.error, ...readRetry(read) };
	}
	return panelState(preview, ({ revision: shown, timelines }) =>
		shown === revision ? { status: "ready" as const, timelines } : { status: "loading" as const },
	);
}
