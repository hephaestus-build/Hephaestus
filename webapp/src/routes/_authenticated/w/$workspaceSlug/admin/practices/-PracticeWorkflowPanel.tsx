import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import {
	getPracticeWorkflowOptions,
	getPracticeWorkflowQueryKey,
} from "@/api/@tanstack/react-query.gen";
import {
	calibrationWorkflow,
	publishPracticeVersions,
	putPracticeVersionsInUse,
	savePracticeDraft,
} from "@/api/sdk.gen";
import type { PracticeVersion, WorkflowBase } from "@/api/types.gen";
import {
	WorkspacePracticePanel,
	type WorkspacePracticePanelProps,
} from "@/areas/learning/catalog/adoption/admin/WorkspacePracticePanel";
import type { WorkflowSetup } from "@/areas/learning/catalog/adoption/admin/WorkspacePracticeWorkflow";
import type { WorkspaceSavedCasesProps } from "@/areas/learning/catalog/adoption/admin/WorkspaceSavedCases";
import { practiceCatalogStructureScope } from "@/areas/learning/hooks/practice-catalog-cache";
import { type PanelState, queryLoadState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { useAuth } from "@/runtime/auth/AuthContext";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { Calibration } from "./-Calibration";
import { useRefreshPractices } from "./-refresh-practices";
import { useWorkflowTest } from "./-use-workflow-test";
import { workflowPreview, versionTitle } from "./-workflow-preview";
import { hasNewerWorkflowDraft, workflowRefusal } from "./-workflow-refusal";

export function PracticeWorkflowPanel({
	practiceSlug,
	...props
}: WorkspacePracticePanelProps & { practiceSlug: string }) {
	const { getUserId } = useAuth();
	const [versions, open] = useState<WorkspaceSavedCasesProps["versions"]>();
	const workflow = usePracticeWorkflow(
		props.workspaceSlug,
		practiceSlug,
		props.state.status === "ready",
		undefined,
		open,
	);
	const state = props.state.status === "ready" ? { ...props.state, workflow } : props.state;
	if (
		versions &&
		state.status === "ready" &&
		workflow.status === "ready" &&
		versions[0].practiceSlug === practiceSlug
	) {
		const depth = props.path.behind.length;
		return (
			<Calibration
				key={JSON.stringify([props.workspaceSlug, getUserId(), practiceSlug])}
				workspaceSlug={props.workspaceSlug}
				versions={versions}
				path={{
					behind: [...props.path.behind, { label: "Practice setup", depth }],
					onClose: (to) => (to === depth ? open(undefined) : props.path.onClose(to)),
				}}
			/>
		);
	}
	return <WorkspacePracticePanel {...props} state={state} />;
}

export function usePracticeWorkflow(
	workspaceSlug: string,
	practiceSlug: string,
	enabled: boolean,
	initial?: string,
	open?: (versions: WorkspaceSavedCasesProps["versions"]) => void,
): PanelState<WorkflowSetup> {
	const path = { workspaceSlug, practiceSlug };

	const [savedVersion, select] = useState<string>();
	const versionId = initial ?? savedVersion;
	const options = getPracticeWorkflowOptions({
		path,
		query: versionId === undefined ? undefined : { versionId },
	});
	const query = useQuery({ ...options, enabled, staleTime: 0, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const refresh = useRefreshPractices(workspaceSlug);
	// The workflow draft that the admin knows of: their own save, or the one that a refusal named.
	const [workflowBase, setWorkflowBase] = useState<WorkflowBase>();
	const readWorkflowDraft = async () => {
		const { data } = await calibrationWorkflow({
			path: { workspaceSlug },
			body: { workflow: practiceSlug },
			throwOnError: true,
		});
		const { draft, draftRevision, practices } = data;
		return {
			source: data.files["workflow.ts"],
			base: { expectedVersion: draft, draftRevision, practices },
		};
	};
	const change = useMutation({
		scope: practiceCatalogStructureScope(workspaceSlug),
		mutationKey: getPracticeWorkflowQueryKey({
			path,
			query: initial === undefined ? undefined : { versionId: initial },
		}),
		gcTime: 0,
		mutationFn: async (send: () => Promise<{ show?: string; message: string }>) => send(),
		onSuccess: async ({ show, message }) => {
			select(show);
			await refresh();
			toast.success(message);
		},
	});
	const preview = query.data;
	const base = preview?.candidate ?? preview?.current;
	const status = base?.status;
	const canTest =
		status != null &&
		!status.removed &&
		status.blockedReason === undefined &&
		(status.workflow.kind === "STANDARD" || status.workflow.kind === "PACKAGE");
	const test = useWorkflowTest(
		workspaceSlug,
		practiceSlug,
		canTest ? base?.id : undefined,
		canTest && initial === undefined ? status.lastTrialId : undefined,
	);
	if (!preview || (query.isError && !problemIsRetryable(query.error))) {
		const state = queryLoadState(query);
		return state.status === "ready" ? { status: "loading" } : state;
	}
	const { expectedVersionId } = preview;
	const selection = (version: PracticeVersion) => ({
		title: versionTitle(version),
		practiceSlug,
		versionId: version.id,
		name: preview.targets.find((row) => row.practiceSlug === practiceSlug)?.name ?? practiceSlug,
	});
	const other = preview.current?.id === base?.id ? preview.previousUse : preview.current;
	const calibration =
		base && canTest && open
			? {
					title: versionTitle(base),
					onTest: () => open([selection(base)]),
					onCompare:
						other?.status &&
						!other.status.removed &&
						other.status.blockedReason === undefined &&
						other.id !== base.id &&
						["STANDARD", "PACKAGE"].includes(other.status.workflow.kind)
							? () => open([selection(other), selection(base)])
							: undefined,
				}
			: undefined;
	const setup = workflowPreview(preview, {
		onSave: (edit) =>
			change.mutate(async () => {
				const source = "files" in edit ? edit.files["workflow.ts"] : undefined;
				const body =
					"files" in edit
						? {
								...edit,
								expectedVersionId,
								...(source !== undefined && workflowBase && { workflowBase }),
							}
						: { ...edit, expectedVersionId, baseVersionId: base?.id };
				const { data } = await savePracticeDraft({ path, body, throwOnError: true });
				if (source !== undefined) {
					// The draft is saved. If this read fails, the next save asks about the draft again.
					const own = await readWorkflowDraft().catch(() => undefined);
					setWorkflowBase(own?.source === source ? own.base : undefined);
				}
				const saved = data.find((row) => row.slug === practiceSlug);
				if (!saved) {
					throw new Error("The response did not include this practice. Refresh its versions.");
				}
				for (const row of data) {
					for (const warning of row.warnings) {
						if (warning.message !== undefined) {
							toast.warning(warning.message);
						}
					}
				}
				return { show: saved.versionId, message: "Draft saved" };
			}),
		onPublish: (targets, confirmNotTested) =>
			change.mutate(async () => {
				const { data } = await publishPracticeVersions({
					path,
					body: { targets, confirmNotTested },
					throwOnError: true,
				});
				const answers = new Map(targets.map((row) => [row.practiceSlug, row.expectation]));
				return {
					show: preview.candidate?.id,
					message: data.some(
						(row) =>
							row.expectation !== undefined && row.expectation !== answers.get(row.practiceSlug),
					)
						? "This version was already published with another answer. Your answer was not saved."
						: "Published. The version in use has not changed.",
				};
			}),
		onUse: (targets) =>
			change.mutate(async () => {
				await putPracticeVersionsInUse({ path, body: { targets }, throwOnError: true });
				// The base names the versions in use before this change. A draft in use needs no base.
				setWorkflowBase(undefined);
				return { message: "Version in use" };
			}),
	});
	const onRefresh = () => {
		const newerDraft = hasNewerWorkflowDraft(change.error) ? readWorkflowDraft() : undefined;
		void Promise.all([query.refetch(), newerDraft])
			.then(([result, draft]) => {
				if (draft) {
					setWorkflowBase(draft.base);
				}
				if (result.isSuccess) {
					change.reset();
				}
			})
			.catch(() => toast.error("We could not refresh the workflow."));
	};
	return {
		status: "ready",
		...setup,
		calibration,
		test:
			base && canTest
				? { ...test, title: versionTitle(base), itemKind: status.workflow.itemKind }
				: undefined,
		pending: change.isPending || (query.isFetching && (change.isError || query.isError)),
		refusal:
			workflowRefusal(change.error, onRefresh) ??
			(query.isError
				? {
						detail: "We could not refresh the workflow.",
						stale: { difference: "Check the latest version before you try again.", onRefresh },
					}
				: undefined),
	};
}
