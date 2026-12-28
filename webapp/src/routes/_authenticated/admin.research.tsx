import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { readRetry } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	adminListWorkspacesOptions,
	checkResearchRemovalsMutation,
	closeResearchDisclosureMutation,
	getConsentStatusOptions,
	adminHasResearchQueryKey,
	listResearchReservedDaysOptions,
	listResearchReservedDaysQueryKey,
	narrowResearchReservedDaysMutation,
	recordResearchRemovalsMutation,
	reserveResearchDaysMutation,
} from "@/api/@tanstack/react-query.gen";
import { releaseResearchDataset } from "@/api/sdk.gen";
import type { AdminWorkspaceView, ResearchDays } from "@/api/types.gen";
import { usePasskeySettings } from "@/areas/accounts/hooks/use-passkey-settings";
import type { InstanceResearchDisclosureListState } from "@/areas/operations/admin/research/InstanceResearchDisclosureList";
import {
	InstanceResearchPage,
	type ResearchPasskeyState,
	type ResearchProgramState,
	type ResearchReleaseDraft,
	type ResearchReleaseOutcome,
	type ResearchWorkspacesState,
} from "@/areas/operations/admin/research/InstanceResearchPage";
import type { InstanceResearchReservedDaysState } from "@/areas/operations/admin/research/InstanceResearchReservedDays";
import {
	readReleaseReceipt,
	releaseFilename,
	serializeCalendarDays,
	startOfDayAfter,
	utcDay,
} from "@/areas/operations/lib/research-release";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { saveBlobFile } from "@/lib/download";
import { instanceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/admin/research")({
	head: instanceAdminHead(PAGE_LABELS["research-datasets"]),
	component: ResearchRoute,
});

function workspaceOption(workspace: AdminWorkspaceView) {
	return {
		id: String(workspace.id),
		label: `${workspace.displayName} (${workspace.workspaceSlug})`,
	};
}

/** Typed calendar days as the client sends them. */
function utcDays({ firstDay, lastDay }: { firstDay?: string; lastDay: string }): ResearchDays {
	return {
		firstDay: firstDay === undefined ? undefined : utcDay(firstDay),
		lastDay: utcDay(lastDay),
	};
}

/**
 * Releases consented research datasets and records what happened to their copies. The server checks
 * every request against the instance's assurance policy, a fresh passkey by default, and owns every
 * fact shown here: the open datasets are read again after each change, and nothing is kept in browser
 * storage.
 */
function ResearchRoute() {
	// The same verification ceremony as Settings; it proves nothing here, the server checks each request.
	const passkeys = usePasskeySettings();
	const consent = useQuery(getConsentStatusOptions({}));
	const workspacesQuery = useQuery(adminListWorkspacesOptions());
	const check = useMutation(checkResearchRemovalsMutation());
	const [checkRetryError, setCheckRetryError] = useState<typeof check.error>(null);
	const refreshOpenDatasets = () => {
		if (!check.isPending) {
			setCheckRetryError(check.error);
			check.mutate({});
		}
	};
	// Read only on request, because the server asks for a recent passkey confirmation. Not cached
	// beyond the page, so a return to it starts unchecked instead of with an older answer.
	const reserved = useQuery({ ...listResearchReservedDaysOptions(), enabled: false, gcTime: 0 });
	const queryClient = useQueryClient();
	const refreshReservedDays = async () => {
		// A first check that still runs would answer this call too, with the days before the change.
		await queryClient.cancelQueries({ queryKey: listResearchReservedDaysQueryKey() });
		await reserved.refetch();
	};
	const [outcome, setOutcome] = useState<ResearchReleaseOutcome | undefined>();
	const [completed, setCompleted] = useState(0);

	const release = useMutation({
		// Never retried: each accepted request records a disclosure.
		retry: false,
		mutationFn: async (draft: ResearchReleaseDraft) => {
			const { data } = await releaseResearchDataset({
				body: {
					workspaceId: draft.workspaceId,
					firstDay: utcDay(draft.firstDay),
					lastDay: utcDay(draft.lastDay),
					useUntil: startOfDayAfter(draft.usePermittedThrough),
				},
				// For this request only: the two calendar days go out as `yyyy-MM-dd`, as the contract says.
				bodySerializer: serializeCalendarDays,
				// The file goes to disk as the server sent it; only its header is read here.
				parseAs: "blob",
				throwOnError: true,
			});
			if (!(data instanceof Blob)) {
				throw new Error("The server did not return a dataset file.");
			}
			const receipt = await readReleaseReceipt(data);
			saveBlobFile(data, releaseFilename(receipt?.datasetId));
			return receipt;
		},
		onMutate: () => {
			setOutcome(undefined);
		},
		onSuccess: (receipt) => {
			setOutcome(receipt === undefined ? { kind: "downloaded" } : { kind: "receipt", receipt });
			setCompleted((count) => count + 1);
			void queryClient.invalidateQueries({ queryKey: adminHasResearchQueryKey() });
			refreshOpenDatasets();
			if (reserved.isFetched || reserved.isFetching) {
				void refreshReservedDays();
			}
		},
	});
	const removal = useMutation({
		...recordResearchRemovalsMutation(),
		onSuccess: (data) => {
			toast.success(
				data.recorded === 1
					? "Recorded the removal of 1 participant"
					: `Recorded the removal of ${data.recorded} participants`,
			);
			refreshOpenDatasets();
		},
		// A lost response can follow a recorded attestation: read the current state, never send it again.
		onError: refreshOpenDatasets,
	});
	const closure = useMutation({
		...closeResearchDisclosureMutation(),
		onSuccess: () => {
			toast.success("Dataset closed. Its participant keys are no longer linked to accounts.");
			void queryClient.invalidateQueries({ queryKey: adminHasResearchQueryKey() });
			refreshOpenDatasets();
		},
		onError: refreshOpenDatasets,
	});

	const reserveDays = useMutation({
		...reserveResearchDaysMutation({ bodySerializer: serializeCalendarDays }),
		onSuccess: () => toast.success("Days reserved"),
		onSettled: () => {
			void refreshReservedDays();
		},
	});
	const narrowDays = useMutation({
		...narrowResearchReservedDaysMutation({ bodySerializer: serializeCalendarDays }),
		onSuccess: () => toast.success("Reserved days changed"),
		onSettled: () => {
			void refreshReservedDays();
		},
	});

	let program: ResearchProgramState;
	if (consent.data) {
		program = {
			status: "ready",
			organization: consent.data.researchOrganization,
			noticeVersion: consent.data.noticeVersion,
		};
	} else if (consent.isError) {
		program = {
			status: "error",
			error: consent.error,
			...readRetry(consent),
		};
	} else {
		program = { status: "loading" };
	}

	const { section } = passkeys;
	let passkey: ResearchPasskeyState;
	if (section.state.status === "ready") {
		passkey = section.state.passkeys.assuranceEnforced
			? {
					status: "required",
					available: section.supported && section.state.passkeys.credentials.length > 0,
					pending: section.pendingAction === "verify",
					error: section.operationError,
					onConfirm: section.onVerify,
				}
			: { status: "notRequired" };
	} else {
		// Export stays offered if the status read fails. The server still checks each request.
		passkey = section.state;
	}

	let workspaces: ResearchWorkspacesState;
	if (workspacesQuery.data) {
		workspaces = {
			status: "ready",
			options: workspacesQuery.data
				.filter((workspace) => workspace.status === "ACTIVE")
				.map(workspaceOption),
		};
	} else if (workspacesQuery.isError) {
		workspaces = {
			status: "error",
			error: workspacesQuery.error,
			...readRetry(workspacesQuery),
		};
	} else {
		workspaces = { status: "loading" };
	}
	const workspaceNames = new Map(
		(workspacesQuery.data ?? []).map((workspace) => [String(workspace.id), workspace.displayName]),
	);

	let openDatasets: InstanceResearchDisclosureListState;
	const checkError = check.error ?? (check.isPending ? checkRetryError : null);
	if (checkError !== null) {
		openDatasets = { status: "error", error: checkError, pending: check.isPending };
	} else if (check.isPending) {
		openDatasets = { status: "loading" };
	} else if (check.data) {
		openDatasets = {
			status: "ready",
			// Each check is one server answer; a dialog belongs to the answer it was opened from.
			revision: check.submittedAt,
			datasets: check.data.map((dataset) => ({
				...dataset,
				workspaceLabel:
					workspaceNames.get(dataset.workspaceId) ?? `Workspace ${dataset.workspaceId}`,
			})),
		};
	} else {
		openDatasets = { status: "unchecked" };
	}

	let reservedDays: InstanceResearchReservedDaysState;
	if (reserved.isError) {
		reservedDays = { status: "error", error: reserved.error, pending: reserved.isFetching };
	} else if (reserved.isFetching) {
		reservedDays = { status: "loading" };
	} else if (reserved.data) {
		reservedDays = {
			status: "ready",
			revision: reserved.dataUpdatedAt,
			periods: reserved.data.map((period) => ({
				...period,
				workspaceLabel: workspaceNames.get(period.workspaceId) ?? `Workspace ${period.workspaceId}`,
			})),
		};
	} else {
		reservedDays = { status: "unchecked" };
	}

	let pendingDatasetId: string | undefined;
	if (removal.isPending) {
		pendingDatasetId = removal.variables.path.datasetId;
	} else if (closure.isPending) {
		pendingDatasetId = closure.variables.path.datasetId;
	}

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["research-datasets"]}
				description="Release pseudonymous research data from people who gave consent. Track each copy."
			/>
			<InstanceResearchPage
				program={program}
				workspaces={workspaces}
				passkey={passkey}
				release={{
					pending: release.isPending,
					error: release.error ?? undefined,
					outcome,
					completed,
					onRelease: (draft) => release.mutate(draft),
				}}
				disclosures={{
					state: openDatasets,
					actionError: removal.error ?? closure.error ?? undefined,
					pendingDatasetId,
					onCheck: refreshOpenDatasets,
					onRecordRemoved: (datasetId, participantKeys) => {
						closure.reset();
						removal.mutate({ path: { datasetId }, body: { participantKeys } });
					},
					onClose: (datasetId, closureKind) => {
						removal.reset();
						closure.mutate({ path: { datasetId }, body: { closure: closureKind } });
					},
				}}
				reservedDays={{
					state: reservedDays,
					// The export offers only active workspaces. The reserved days of the others are listed too.
					workspaces: (workspacesQuery.data ?? [])
						.filter((workspace) => workspace.status !== "PURGED")
						.map(workspaceOption),
					pending: reserveDays.isPending || narrowDays.isPending,
					actionError: reserveDays.error ?? narrowDays.error ?? undefined,
					onCheck: () => {
						void refreshReservedDays();
					},
					onReserve: ({ workspaceId, firstDay, lastDay }) => {
						narrowDays.reset();
						reserveDays.mutate({
							body: { workspaceId, days: utcDays({ firstDay, lastDay }) },
						});
					},
					onNarrow: ({ workspaceId, days }, keep) => {
						reserveDays.reset();
						narrowDays.mutate({
							body: { workspaceId, reserved: days, keep: keep.map(utcDays) },
						});
					},
				}}
			/>
			<ConfirmAccessDialog {...passkeys.confirmation} />
		</PageLayout>
	);
}
