import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	endConnectionProjectMutation,
	getConnectionProjectOptions,
	includeConnectionProjectsMutation,
	listAvailableConnectionProjectsInfiniteOptions,
	listConnectionProjectsOptions,
	listConnectionProjectsQueryKey,
	updateConnectionProjectMutation,
	updateConnectionProjectsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ConnectionProject, ListConnectionProjectsData } from "@/api/types.gen";
import { removalState } from "@/areas/context/connections/lib/removed-work";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";
import { useWorkspaceTools } from "@/domain/workspaces/workspace-tools";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const connectionProjectsKey = (path: ListConnectionProjectsData["path"]) =>
	listConnectionProjectsQueryKey({ path });

interface Target {
	kind: string | undefined;
	workspaceSlug: string;
	connectionId: number | undefined;
	/** The server refuses each step while the connection is not active. */
	active: boolean;
	/** A sync that runs changes the states, so the list reads quickly until it ends. */
	syncing: boolean;
	/** A step changes what the sync status, the history and the setup summary show. */
	onChanged: () => void;
}

/** Several connections can read one project. Only one of them writes the reviews. */
function readerNote({ acting, alsoReadBy, reason }: ConnectionProject) {
	if (reason !== undefined || acting || alsoReadBy.length === 0) {
		return reason;
	}
	return "Another connection reviews the work in this project.";
}

/**
 * The projects that a GitLab connection includes or has paused, the steps the server allows on each,
 * and the projects it can include. The removal dialog reads what the removal erases when it opens.
 */
export function useConnectionProjects({
	workspaceSlug,
	connectionId,
	kind,
	active,
	syncing,
	onChanged,
}: Target) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, connectionId: connectionId ?? -1 };
	const enabled = kind === "GITLAB" && active && connectionId !== undefined;

	const listOptions = listConnectionProjectsOptions({ path });
	const list = useQuery({
		...listOptions,
		enabled,
		// A new project is imported before the sync status knows it.
		refetchInterval: ({ state }) =>
			syncPollInterval(
				syncing || (state.data?.projects.some((project) => project.state === "importing") ?? false),
			),
	});
	useQueryReadRefusal(listOptions.queryKey, list.isError, list.error);
	const projects = retainedRead(list);
	const refresh = () => {
		void queryClient.invalidateQueries({ queryKey: listOptions.queryKey });
		onChanged();
	};

	const [pendingId, setPendingId] = useState<string>();
	const update = useMutation({
		...updateConnectionProjectMutation(),
		onSuccess: ({ path: name, state }, { body }) => {
			if (body.acting === true) {
				toast.success(`This connection now reviews the work in ${name}`);
				return;
			}
			toast.success(state === "paused" ? "Project paused" : "Project resumed");
		},
		onError: (error, { body }) => {
			let failed = "Couldn’t change which connection reviews the work";
			if (body.paused !== undefined) {
				failed = `Couldn’t ${body.paused ? "pause" : "resume"} the project`;
			}
			toast.error(failed, { description: problemDetailOf(error) });
		},
		onSettled: () => {
			setPendingId(undefined);
			refresh();
		},
	});
	const change = (
		{ nativeId }: { nativeId: string },
		body: { paused: boolean } | { acting: true },
	) => {
		setPendingId(nativeId);
		update.mutate({ path: { ...path, nativeId }, body });
	};

	const followNew = useMutation({
		...updateConnectionProjectsMutation(),
		onSuccess: (stored, { path: target }) => {
			queryClient.setQueryData(listConnectionProjectsOptions({ path: target }).queryKey, stored);
		},
		onError: (error) => {
			toast.error("Couldn’t change whether new projects are included", {
				description: problemDetailOf(error),
			});
		},
		onSettled: refresh,
	});

	// The dialog belongs to a project on the list. When the project leaves the list, also because the
	// read is refused or the connection stops, the dialog closes and does not open again by itself.
	const listed = projects.data?.projects ?? [];
	const [endingId, setEndingId] = useState<string>();
	if (
		endingId !== undefined &&
		!(enabled && listed.some(({ nativeId }) => nativeId === endingId))
	) {
		setEndingId(undefined);
	}
	const detailOptions = getConnectionProjectOptions({
		path: { ...path, nativeId: endingId ?? "" },
	});
	const detail = useQuery({
		...detailOptions,
		enabled: enabled && endingId !== undefined,
		// The version must be the current one, and what a removal erases depends on the other connections.
		staleTime: 0,
		gcTime: 0,
	});
	const end = useMutation({
		...endConnectionProjectMutation(),
		onSuccess: (_, { path: removed }) => {
			toast.success("Project removed");
			// A dialog that opened for another project in the meantime stays.
			setEndingId((current) => (current === removed.nativeId ? undefined : current));
		},
		onError: (error) => {
			// The project changed after the dialog read it. The dialog stays and reads it again.
			if (problemStatusOf(error) === 409) {
				toast.error("This project changed. Review the updated list before removing it.");
				void queryClient.invalidateQueries({ queryKey: detailOptions.queryKey });
				return;
			}
			toast.error("Couldn’t remove the project", { description: problemDetailOf(error) });
		},
		onSettled: () => {
			setPendingId(undefined);
			refresh();
		},
	});
	const version = detail.data?.project.version;
	const workspaceTools = useWorkspaceTools();

	const [addOpen, setAddOpen] = useState(false);
	if (addOpen && !enabled) {
		setAddOpen(false);
	}
	const available = useInfiniteQuery({
		...listAvailableConnectionProjectsInfiniteOptions({ path }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
		enabled: addOpen && enabled,
		// Each open reads again, so a project shared with the token a moment ago appears.
		staleTime: 0,
		retry: false,
	});
	// The admin chooses from all of them, so the list reads to its end.
	useEveryPage(available);
	const candidates = loadedPages(available.data).flatMap((page) => page.content);
	let candidateState:
		| { status: "loading" }
		| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
		| { status: "ready"; items: { nativeId: string; name: string }[] };
	if (available.isError) {
		candidateState = { status: "error", error: available.error, ...readRetry(available) };
	} else if (loadedPages(available.data).length === 0 || available.hasNextPage) {
		candidateState = { status: "loading" };
	} else {
		candidateState = {
			status: "ready",
			items: candidates.map(({ nativeId, path: name }) => ({ nativeId, name })),
		};
	}
	const include = useMutation({
		...includeConnectionProjectsMutation(),
		onSettled: refresh,
	});

	return {
		enabled,
		entries: listed.map((project) => ({
			nativeId: project.nativeId,
			name: project.path,
			state: project.state,
			acting: project.acting,
			reason: readerNote(project),
			updatedAt: project.updatedAt,
			can: project.can,
		})),
		state: projects.state,
		newProjects:
			projects.data === undefined
				? undefined
				: {
						included: projects.data.newProjects,
						pending: followNew.isPending,
						onChange: (newProjects: boolean) => {
							followNew.mutate({ path, body: { newProjects } });
						},
					},
		pendingId,
		onPause: (project: { nativeId: string }) => change(project, { paused: true }),
		onResume: (project: { nativeId: string }) => change(project, { paused: false }),
		onAct: (project: { nativeId: string }) => change(project, { acting: true }),
		endingId,
		ending: removalState(detail, workspaceTools),
		onEndingChange: (project: { nativeId: string } | undefined) => {
			setEndingId(project?.nativeId);
		},
		onEnd: ({ nativeId }: { nativeId: string }) => {
			if (version === undefined) {
				return;
			}
			setPendingId(nativeId);
			end.mutate({ path: { ...path, nativeId }, query: { version } });
		},
		addOpen,
		onAddOpenChange: setAddOpen,
		available: candidateState,
		/** Resolves with what the server included and what it refused, each with its reason. */
		onInclude: async (nativeIds: readonly string[]) => {
			const { results } = await include.mutateAsync({
				path,
				body: {
					projects: candidates
						.filter((candidate) => nativeIds.includes(candidate.nativeId))
						.map(({ nativeId, path: projectPath }) => ({ nativeId, path: projectPath })),
				},
			});
			return results;
		},
	};
}
