import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { readRetry } from "@/components/common/panel-state";

import {
	getPracticeRepositoryQueryKey,
	setPracticeRepositoryMutation,
	unsetPracticeRepositoryMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	PracticeRepository,
	SetPracticeRepositoryError,
	SetPracticeRepositoryRequest,
} from "@/api/types.gen";
import type {
	PracticeRepositoryCardState,
	PracticeRepositoryRequest,
	PracticeRepositorySettingControl,
} from "@/areas/practices/admin/practices/WorkspacePracticeRepositoryCard";
import {
	usePracticeRepositoryRead,
	usePracticeRepositoryRefresh,
	useRecentSignIn,
} from "@/areas/practices/hooks/use-practice-repository";
import { useMonitoredRepositories } from "@/hooks/use-monitored-repositories";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/**
 * The practice repository card on Practice setup, which sets, changes and unsets the practice
 * repository of a workspace (ADR 0118). Every write asks for a recent sign-in.
 */
export function usePracticeRepositorySetting(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const [request, setRequest] = useState<PracticeRepositoryRequest>();
	const recentSignIn = useRecentSignIn();
	const { query: repositoryQuery, repository } = usePracticeRepositoryRead(workspaceSlug);
	const { refreshSetting } = usePracticeRepositoryRefresh(workspaceSlug);

	const choosing = request !== undefined && request.action !== "unset";
	const repositories = useMonitoredRepositories(workspaceSlug, choosing);

	// Each write keeps its dialog open and busy until the page shows the result, then ends the
	// request: a dialog closed earlier would hand focus to a control that the reload replaces.
	const endSetting = (refusal?: { reason: string; directoryError?: string }) =>
		setRequest((current) => {
			if (current?.phase !== "pending") {
				return current;
			}
			return refusal === undefined
				? undefined
				: { action: current.action, phase: "refused", ...refusal };
		});

	const settingSaved = async (saved: PracticeRepository | null, toastText: string) => {
		// The answer is the setting now, so the card shows it even if the read after it fails. "None"
		// is `null`, the value the client hands over for the read's empty 204.
		queryClient.setQueryData<PracticeRepository | null>(
			getPracticeRepositoryQueryKey({ path: { workspaceSlug } }),
			saved,
		);
		await refreshSetting();
		endSetting();
		toast.success(toastText);
	};
	// Set and Unset refuse with the same problem shape, so one type covers both.
	const settingRefused = async (error: SetPracticeRepositoryError) => {
		const stepUp = stepUpChallengeOf(error);
		if (stepUp !== undefined) {
			endSetting();
			recentSignIn.ask(stepUp);
			return;
		}
		// A refusal can mean the setting changed meanwhile, such as an Unset that another admin got
		// to first: show it as it now is, beside the reason.
		await refreshSetting();
		const [directoryMessage] = error.errors?.directory ?? [];
		endSetting({
			reason: problemDetailOf(error),
			directoryError:
				directoryMessage === undefined ? undefined : `The directory ${directoryMessage}.`,
		});
	};

	const set = useMutation({
		...setPracticeRepositoryMutation(),
		onSuccess: async (saved) => settingSaved(saved, "Practice repository saved"),
		onError: settingRefused,
	});
	const unset = useMutation({
		...unsetPracticeRepositoryMutation(),
		onSuccess: async () => settingSaved(null, "Practice repository unset"),
		onError: settingRefused,
	});

	let state: PracticeRepositoryCardState;
	if (repository === null) {
		state = { status: "empty" };
	} else if (repository !== undefined) {
		state = { status: "set", repository };
	} else if (repositoryQuery.isError) {
		state = {
			status: "error",
			error: repositoryQuery.error,
			...readRetry(repositoryQuery),
		};
	} else {
		state = { status: "loading" };
	}

	const setting: PracticeRepositorySettingControl = {
		request,
		repositories,
		onOpen: (action) => setRequest({ action, phase: "confirming" }),
		// A dialog asks to close on Cancel, Escape or a press outside. While its request runs, it stays.
		onCancel: () => setRequest((open) => (open?.phase === "pending" ? open : undefined)),
		onSave: (body: SetPracticeRepositoryRequest) => {
			setRequest({ action: request?.action === "change" ? "change" : "set", phase: "pending" });
			set.mutate({ path: { workspaceSlug }, body });
		},
		onUnset: () => {
			setRequest({ action: "unset", phase: "pending" });
			unset.mutate({ path: { workspaceSlug } });
		},
	};

	return { card: { state, setting }, confirmation: recentSignIn.confirmation };
}
