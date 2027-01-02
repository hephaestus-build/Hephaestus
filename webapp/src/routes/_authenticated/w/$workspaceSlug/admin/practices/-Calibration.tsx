import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	listTestCasesInfiniteOptions,
	getPracticeComparisonOptions,
	getPracticeComparisonQueryKey,
} from "@/api/@tanstack/react-query.gen";
import {
	saveTestCase,
	editTestCaseNote,
	deleteTestCase,
	planPracticeComparison,
	startPracticeComparison,
} from "@/api/sdk.gen";
import type { ComparisonPlan, ComparisonStarted, ComparisonTest } from "@/api/types.gen";
import { CalibrationCalls } from "@/areas/evaluation/traces/CalibrationCalls";
import { useCalibrationCalls } from "@/areas/evaluation/traces/use-review-calls";
import type { VersionTest } from "@/areas/learning/catalog/adoption/admin/calibration";
import {
	WorkspaceCalibrationLevel,
	type WorkspaceCalibrationLevelProps,
} from "@/areas/learning/catalog/adoption/admin/WorkspaceCalibrationLevel";
import type { WorkspaceSavedCasesProps } from "@/areas/learning/catalog/adoption/admin/WorkspaceSavedCases";
import { useCancelReview } from "@/areas/reviews/runs/use-cancel-review";
import { useStaffRunStep } from "@/areas/reviews/runs/use-run-step";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { reviewStopReasonSentence } from "@/domain/reviews/review-status-defs";
import { queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { loadedPages, nextCursorOf, pageContents } from "@/runtime/tanstack-query/list-pages";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

function CalibrationCallsContainer({
	path,
}: {
	path: { workspaceSlug: string; reviewId: string };
}) {
	const { detail, ...calls } = useCalibrationCalls(path);
	const step = useStaffRunStep(path.workspaceSlug, detail.link, 15_000);
	return <CalibrationCalls {...calls} detail={detail.withStep(step)} />;
}

type State = WorkspaceCalibrationLevelProps["state"];
interface Chosen {
	caseRef: string;
	plan: ComparisonPlan;
	/** One key for each reviewed plan, so that a repeated start gives the same tests. */
	key: string;
}
type Pending = WorkspaceSavedCasesProps["pending"] | "start" | { cancel: string };
function reasonText(reason: string) {
	switch (reason) {
		case "CANCELLED_BY_REQUESTER": {
			return "You cancelled this test.";
		}
		case "REPORT_REMOVED": {
			return "The result was removed.";
		}
		case "CHECK_WITHHELD": {
			return "You can see this answer only while you belong to the team and its mentor is on.";
		}
		case "NO_RESULT": {
			return "The test ended without an answer.";
		}
		default: {
			return reviewStopReasonSentence(reason);
		}
	}
}
function testView(
	workspaceSlug: string,
	{ title, name }: WorkspaceSavedCasesProps["versions"][0],
	{ reason, ...test }: ComparisonTest,
	cancel: (id: string) => void,
	cancelling?: string,
): VersionTest {
	const { reviewId, state } = test;
	const open = state === "queued" || state === "running";
	return {
		...test,
		title,
		name,
		reason: reason === undefined ? undefined : reasonText(reason),
		calls:
			state === "queued" ? undefined : (
				<CalibrationCallsContainer path={{ workspaceSlug, reviewId }} />
			),
		onCancel: open ? () => cancel(reviewId) : undefined,
		cancelling: cancelling === reviewId,
	};
}
function unavailable(error: unknown) {
	const status = problemStatusOf(error);
	return status === 401 || status === 403 || status === 404;
}
export function Calibration({
	workspaceSlug,
	versions,
	path,
}: {
	workspaceSlug: string;
	versions: WorkspaceSavedCasesProps["versions"];
	path: LevelPath;
}) {
	const state = useCalibration(workspaceSlug, versions);
	return (
		<WorkspaceCalibrationLevel
			action={versions.length === 1 ? "Test workflow" : "Compare versions"}
			path={path}
			state={state}
		/>
	);
}
function refusalFor(error: unknown) {
	if (error == null) {
		return;
	}
	return unavailable(error)
		? "This saved work is unavailable. Choose work you can still read."
		: problemDetailOf(error);
}
function casePending(pending: Pending): WorkspaceSavedCasesProps["pending"] {
	if (pending === "start" || (typeof pending === "object" && "cancel" in pending)) {
		return;
	}
	return pending;
}
function useCalibration(
	workspaceSlug: string,
	versions: WorkspaceSavedCasesProps["versions"],
): State {
	const path = { workspaceSlug };
	const practiceVersionIds = versions.map((version) => version.versionId);
	const [chosen, setChosen] = useState<Chosen>();
	const [started, show] = useState<ComparisonStarted>();
	const comparisonId = started?.comparisonId;
	const options = listTestCasesInfiniteOptions({ path });
	const list = useInfiniteQuery({
		...options,
		initialPageParam: { path },
		getNextPageParam: nextCursorOf,
		enabled: !started,
		staleTime: 0,
		gcTime: 0,
		retry: false,
		refetchInterval: 15_000,
	});
	useQueryReadRefusal(options.queryKey, list.isError, list.error);
	const client = useQueryClient();
	const { mutateAsync: cancelReview } = useCancelReview(workspaceSlug);
	const reportPath = { workspaceSlug, comparisonId: comparisonId ?? "" };
	const report = useEvidenceRead({
		...getPracticeComparisonOptions({ path: reportPath }),
		enabled: comparisonId !== undefined,
		refetchInterval: ({ state }) => {
			if (state.status === "error") {
				return false;
			}
			return state.data?.tests.some(
				(test) => test.state === "queued" || test.state === "running",
			) === true
				? 3000
				: 15_000;
		},
	});
	const change = useMutation({
		gcTime: 0,
		retry: false,
		onError: (err) => {
			if (unavailable(err) && !started) {
				void list.refetch();
			}
		},
		mutationFn: async ({ send }: { pending: Pending; send: () => Promise<void> }) => send(),
	});
	const pending = change.isPending ? change.variables.pending : undefined;
	function choose() {
		setChosen(undefined);
		show(undefined);
		change.reset();
	}
	const missing: State = {
		status: "ready",
		view: {
			kind: "unavailable",
			onChoose: () => {
				void list.refetch().then((result) => {
					if (result.isSuccess) {
						choose();
					}
				});
			},
		},
	};
	if (
		(report.status === "error" && unavailable(report.error)) ||
		(!started && unavailable(list.error)) ||
		(unavailable(change.error) && (chosen || started))
	) {
		return missing;
	}
	const { error } = change;
	const refusal = refusalFor(error);
	if (started) {
		if (report.status !== "ready") {
			return report;
		}
		const { data } = report;
		const cancel = (reviewId: string) => {
			change.mutate({
				pending: { cancel: reviewId },
				send: async () => {
					await cancelReview(reviewId);
					await client.invalidateQueries({
						queryKey: getPracticeComparisonQueryKey({ path: reportPath }),
					});
				},
			});
		};
		const cancelling =
			typeof pending === "object" && "cancel" in pending ? pending.cancel : undefined;
		const tests = versions.flatMap((version) => {
			const test = data.tests.find((row) => row.practiceVersionId === version.versionId);
			return test ? [testView(workspaceSlug, version, test, cancel, cancelling)] : [];
		});
		if (tests.length !== versions.length) {
			return missing;
		}
		return {
			status: "ready",
			refusal,
			view: {
				kind: "report",
				report: { saved: data.saved, tests },
			},
		};
	}
	const load = queryLoadState(list);
	if (load.status !== "ready") {
		return load;
	}
	if (!list.isFetchedAfterMount) {
		return { status: "loading" };
	}
	const cases = unavailable(error)
		? []
		: pageContents(loadedPages(list.data)).map((item) => ({ ...item, caseRef: item.id }));
	const selection: WorkspaceSavedCasesProps = {
		versions,
		cases,
		pending: list.isFetchingNextPage ? "more" : casePending(pending),
		onMore: list.hasNextPage
			? () => {
					void list.fetchNextPage();
				}
			: undefined,
		onSave: (body, done) =>
			change.mutate({
				pending: "save",
				send: async () => {
					const { data } = await saveTestCase({ path, body, throwOnError: true });
					await list.refetch();
					done(data.id);
				},
			}),
		onEditNote: (caseRef, note, done) =>
			change.mutate({
				pending: "note",
				send: async () => {
					await editTestCaseNote({
						path: { workspaceSlug, caseId: caseRef },
						body: { note },
						throwOnError: true,
					});
					await list.refetch();
					done();
				},
			}),
		onDelete: (caseRef) =>
			change.mutate({
				pending: { deleting: caseRef },
				send: async () => {
					await deleteTestCase({ path: { workspaceSlug, caseId: caseRef }, throwOnError: true });
					await list.refetch();
				},
			}),
		onPlan: (caseRef) =>
			change.mutate({
				pending: "plan",
				send: async () => {
					const { data } = await planPracticeComparison({
						path,
						body: { caseRef, practiceVersionIds },
						throwOnError: true,
					});
					setChosen({ caseRef, plan: data, key: crypto.randomUUID() });
				},
			}),
	};
	if (chosen) {
		const saved = cases.find((row) => row.caseRef === chosen.caseRef);
		if (!saved) {
			return missing;
		}
		const { estimatedCost, limitations } = chosen.plan;
		const planned = versions.flatMap(({ title, name, versionId }) => {
			const plan = chosen.plan.versions.find((row) => row.practiceVersionId === versionId);
			return plan ? [{ title, name, scope: plan.scope, model: plan.model }] : [];
		});
		return {
			status: "ready",
			refusal,
			view: {
				kind: "plan",
				selection,
				plan: { saved, estimatedCost, limitations, versions: planned },
				starting: pending === "start",
				onEdit: choose,
				onStart: () =>
					change.mutate({
						pending: "start",
						send: async () => {
							const { data } = await startPracticeComparison({
								path,
								body: { caseRef: chosen.caseRef, practiceVersionIds },
								headers: { "Idempotency-Key": chosen.key },
								throwOnError: true,
							});
							show(data);
						},
					}),
			},
		};
	}
	return { status: "ready", refusal, view: { kind: "cases", selection } };
}
