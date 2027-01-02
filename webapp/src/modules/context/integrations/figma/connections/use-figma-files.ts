import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import {
	checkFigmaSelectionOptions,
	listFigmaSelectionsOptions,
	removeFigmaSelectionMutation,
	selectFigmaFilesMutation,
} from "@/api/@tanstack/react-query.gen";
import type { SelectFigmaFiles } from "@/api/types.gen";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
/**
 * The files and folders of one connection, with the step that includes one more. `interrupted` is
 * the choice that a confirmation of the sign-in stopped, and the step starts from it again.
 */
export function useFigmaFiles(
	workspaceSlug: string,
	connectionId: number | undefined,
	interrupted: SelectFigmaFiles | undefined,
) {
	const path = { workspaceSlug, connectionId: connectionId ?? 0 };
	const options = listFigmaSelectionsOptions({ path });
	const selections = useQuery({ ...options, gcTime: 0, enabled: connectionId !== undefined });
	useQueryReadRefusal(options.queryKey, selections.isError, selections.error);
	const { state, data } = retainedRead(selections);
	const [endingId, setEndingId] = useState<string>();
	const [initial, setInitial] = useState(interrupted);
	const [includeOpen, setIncludeOpen] = useState(interrupted !== undefined);
	const [checkedScope, setCheckedScope] = useState(interrupted?.scope);
	const check = useQuery({
		...checkFigmaSelectionOptions({ path, query: { scope: checkedScope ?? "" } }),
		gcTime: 0,
		// The admin asked and waits for the answer. Only a new press asks again.
		retry: false,
		staleTime: Infinity,
		enabled: connectionId !== undefined && checkedScope !== undefined,
	});
	const include = useMutation({
		...selectFigmaFilesMutation(),
		onSuccess: async () => {
			setIncludeOpen(false);
			setCheckedScope(undefined);
			await selections.refetch();
		},
		// The confirmation of the sign-in takes the place of the choice, and gives it back.
		onError: (error, { body }) => {
			if (stepUpChallengeOf(error)) {
				setInitial(body);
				setIncludeOpen(false);
			}
		},
	});
	const remove = useMutation({
		...removeFigmaSelectionMutation(),
		onSuccess: async () => {
			setEndingId(undefined);
			await selections.refetch();
		},
		onError: (error) =>
			toast.error("Couldn’t remove the selection", { description: problemDetailOf(error) }),
	});
	function checked() {
		if (check.isFetching) {
			return { status: "checking" as const };
		}
		if (check.isError) {
			return { status: "error" as const, message: problemDetailOf(check.error) };
		}
		if (checkedScope === undefined || !check.data) {
			return { status: "idle" as const };
		}
		return {
			status: "checked" as const,
			scope: checkedScope,
			...check.data,
			files: check.data.files ?? 0,
			pending: include.isPending,
			error:
				include.isError && !stepUpChallengeOf(include.error)
					? problemDetailOf(include.error)
					: undefined,
		};
	}
	function reset() {
		setCheckedScope(undefined);
		include.reset();
	}
	return {
		confirmation: {
			error: include.error,
			reset: () => {
				include.reset();
				setIncludeOpen(true);
			},
			draft: include.variables?.body,
		},
		props: {
			state,
			selections: data ?? [],
			removingId: remove.isPending ? remove.variables.path.selection : undefined,
			endingId,
			onEndingChange: (selection: { id: string } | undefined) => setEndingId(selection?.id),
			onEnd: (selection: { id: string }) =>
				remove.mutate({ path: { ...path, selection: selection.id } }),
			includeOpen,
			onIncludeOpenChange: (open: boolean) => {
				reset();
				setInitial(undefined);
				setIncludeOpen(open);
			},
			initial,
			check: checked(),
			onCheck: (scope: string) => {
				if (scope === checkedScope) {
					void check.refetch();
				} else {
					setCheckedScope(scope);
				}
			},
			onChange: reset,
			onInclude: (scope: string, workspaceVisible: boolean) =>
				include.mutate({ path, body: { scope, workspaceVisible } }),
		},
	};
}
