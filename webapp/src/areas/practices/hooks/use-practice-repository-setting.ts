import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { readRetry } from "@/components/common/panel-state";

import {
	getPracticeRepositoryQueryKey,
	listPracticesOptions,
	listReviewItemsInfiniteOptions,
	setPracticeRepositoryMutation,
	syncPracticeRepositoryMutation,
	unsetPracticeRepositoryMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	PracticeRepository,
	SetPracticeRepositoryError,
	SetPracticeRepositoryRequest,
} from "@/api/types.gen";
import type {
	MonitoredRepositoryOptions,
	PracticeRepositoryCardState,
	PracticeRepositoryRequest,
	PracticeRepositorySettingControl,
	PracticeRepositorySyncControl,
	PracticeRepositorySyncRequest,
} from "@/areas/practices/admin/practices/WorkspacePracticeRepositoryCard";
import {
	usePracticeRepositoryRead,
	usePracticeRepositoryRefresh,
	useRecentSignIn,
} from "@/areas/practices/hooks/use-practice-repository";
import { ITEM_KIND } from "@/lib/item-kinds";
import {
	problemDetailOf,
	problemKindOf,
	problemStatusOf,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";

const PICKER_PAGE_SIZE = 100;

/** Whether the setting, as a read gives it, still names this repository and directory. */
const isSetting = (now: PracticeRepository | null | undefined, sent: PracticeRepository) =>
	now?.repositoryItemId === sent.repositoryItemId && now.directory === sent.directory;

/** Whether a failed request can have done its work on the server: no answer came, or a server failure. */
const mayHaveRun = (error: unknown) => {
	const kind = problemKindOf(problemStatusOf(error));
	return kind === "no-answer" || kind === "server";
};

/** A Sync now, with the setting it was sent for: under another one, it says nothing. */
type SentSync = PracticeRepositorySyncRequest & { setting: PracticeRepository };

/**
 * The practice repository card on Practice setup, which sets, changes, unsets and syncs the practice
 * repository of a workspace (ADR 0118). Every write but Sync now asks for a recent sign-in.
 */
export function usePracticeRepositorySetting(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const [request, setRequest] = useState<PracticeRepositoryRequest>();
	const [syncRequest, setSyncRequest] = useState<SentSync>();
	// A card that the reader left can no longer say why its sync failed.
	const mounted = useRef(false);
	useEffect(() => {
		mounted.current = true;
		return () => {
			mounted.current = false;
		};
	}, []);
	const recentSignIn = useRecentSignIn();
	const { query: repositoryQuery, repository } = usePracticeRepositoryRead(workspaceSlug);
	const { refreshSetting } = usePracticeRepositoryRefresh(workspaceSlug);
	const repositoryKey = getPracticeRepositoryQueryKey({ path: { workspaceSlug } });
	// The page reads the same list, so this shares its cache.
	const practicesQuery = useQuery(listPracticesOptions({ path: { workspaceSlug } }));

	const choosing = request !== undefined && request.action !== "unset";
	const repositoriesQuery = useInfiniteQuery({
		...listReviewItemsInfiniteOptions({
			path: { workspaceSlug },
			query: { itemKind: ITEM_KIND.repository, size: PICKER_PAGE_SIZE },
		}),
		...offsetPageParams,
		enabled: choosing,
	});
	// One repository is chosen from all of them, so the list reads to its end.
	useEveryPage(repositoriesQuery);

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
		queryClient.setQueryData<PracticeRepository | null>(repositoryKey, saved);
		// A sync that failed before this save has nothing left to explain. One that runs still can.
		setSyncRequest((current) => (current?.phase === "pending" ? current : undefined));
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

	const sync = useMutation({
		...syncPracticeRepositoryMutation(),
		onMutate: () => {
			// Only a set repository offers Sync now.
			const sent: SentSync | undefined = repository
				? { phase: "pending", setting: repository }
				: undefined;
			setSyncRequest(sent);
			return sent;
		},
		onSuccess: async (report, _variables, sent) => {
			// The answer is the last sync now, so the card shows it even if the read after it fails.
			queryClient.setQueryData<PracticeRepository | null>(repositoryKey, (now) =>
				now && sent && isSetting(now, sent.setting) ? { ...now, lastSync: report } : now,
			);
			await refreshSetting();
			setSyncRequest((current) => (current === sent ? undefined : current));
			// Neutral, because a sync that finished can still have changed nothing: the report says.
			toast.info("Practice repository sync finished");
		},
		onError: async (error, _variables, sent) => {
			// A failure can mean that the setting changed, or that another sync finished, meanwhile.
			await refreshSetting();
			const unknown = mayHaveRun(error);
			const now = queryClient.getQueryData<PracticeRepository | null>(repositoryKey);
			if (sent && mounted.current && isSetting(now, sent.setting)) {
				const { setting } = sent;
				setSyncRequest(
					unknown
						? { phase: "unknown", setting }
						: { phase: "refused", reason: problemDetailOf(error), setting },
				);
				return;
			}
			// ADR 0027: the card is gone, or it shows another setting, so the failure is said here.
			setSyncRequest((current) => (current === sent ? undefined : current));
			toast.error(
				unknown
					? "We do not know if the practice repository sync ran"
					: "We could not sync the practice repository",
				{ description: problemDetailOf(error) },
			);
		},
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

	let repositories: MonitoredRepositoryOptions;
	if (repositoriesQuery.isError) {
		repositories = {
			status: "error",
			error: repositoriesQuery.error,
			...readRetry(repositoriesQuery),
		};
	} else if (repositoriesQuery.isPending || repositoriesQuery.hasNextPage) {
		repositories = { status: "loading" };
	} else {
		// A repository the workspace removed keeps its item, but the workspace no longer monitors it.
		// One with no record behind it has only the kind's word for a label.
		const monitored = new Map(
			loadedPages(repositoriesQuery.data)
				.flatMap((page) => page.content)
				.filter((item) => item.removedAt === undefined)
				.map((item) => [
					item.id,
					item.provider === undefined ? `Repository ${item.id}` : item.label,
				]),
		);
		repositories = {
			status: "ready",
			options: [...monitored].map(([itemId, name]) => ({ itemId, name })),
		};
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

	const syncControl: PracticeRepositorySyncControl = {
		request:
			syncRequest !== undefined && isSetting(repository, syncRequest.setting)
				? syncRequest
				: undefined,
		onSync: () => sync.mutate({ path: { workspaceSlug } }),
		practiceSlugs: new Set(practicesQuery.data?.map((practice) => practice.slug)),
	};

	return { card: { state, setting, sync: syncControl }, confirmation: recentSignIn.confirmation };
}
