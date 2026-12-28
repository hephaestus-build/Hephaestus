import { useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import {
	listPracticeCasesInfiniteOptions,
	getPracticeComparisonOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	savePracticeCase,
	editPracticeCaseNote,
	deletePracticeCase,
	planPracticeComparison,
	startPracticeComparison,
	cancelReview,
} from "@/api/sdk.gen";
import type { ComparisonPlan, ComparisonStarted, ComparisonTest } from "@/api/types.gen";
import type { VersionTest } from "@/areas/practices/admin/practices/calibration";
import {
	WorkspaceCalibrationLevel,
	type WorkspaceCalibrationLevelProps,
} from "@/areas/practices/admin/practices/WorkspaceCalibrationLevel";
import type { WorkspaceSavedCasesProps } from "@/areas/practices/admin/practices/WorkspaceSavedCases";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { reviewStopReasonSentence } from "@/components/practice-vocabulary/review-status-defs";
import { queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { loadedPages, nextCursorOf, pageContents } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { CalibrationSteps } from "./-CalibrationSteps";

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
		case "RESULT_WITHHELD": {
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
	cancelling: string | undefined,
	inDrawer: boolean,
): VersionTest {
	const { reviewId, state } = test;
	const open = state === "queued" || state === "running";
	return {
		...test,
		title,
		name,
		reason: reason === undefined ? undefined : reasonText(reason),
		steps:
			state === "queued" || !inDrawer ? undefined : (
				<CalibrationSteps path={{ workspaceSlug, reviewId }} />
			),
		onCancel: open ? () => cancel(reviewId) : undefined,
		cancelling: cancelling === reviewId,
	};
}
function unavailable(error: unknown) {
	const status = problemStatusOf(error);
	return status === 401 || status === 403 || status === 404;
}
interface CalibrationAddress {
	id?: string;
	onChange: (id: string | undefined) => void;
}

export function Calibration({
	workspaceSlug,
	versions,
	path,
	comparison,
}: {
	workspaceSlug: string;
	versions: WorkspaceSavedCasesProps["versions"];
	path?: LevelPath;
	comparison?: CalibrationAddress;
}) {
	const state = useCalibration(workspaceSlug, versions, path !== undefined, comparison);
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
	inDrawer: boolean,
	address: CalibrationAddress | undefined,
): State {
	const path = { workspaceSlug };
	const practiceVersionIds = versions.map((version) => version.versionId);
	const [chosen, setChosen] = useState<Chosen>();
	const [started, show] = useState<ComparisonStarted>();
	const comparisonId = address?.id ?? started?.comparisonId;
	const options = listPracticeCasesInfiniteOptions({ path });
	const list = useInfiniteQuery({
		...options,
		initialPageParam: { path },
		getNextPageParam: nextCursorOf,
		enabled: comparisonId === undefined,
		staleTime: 0,
		gcTime: 0,
		retry: false,
		refetchInterval: 15_000,
	});
	useQueryReadRefusal(options.queryKey, list.isError, list.error);
	const reportOptions = getPracticeComparisonOptions({
		path: { workspaceSlug, comparisonId: comparisonId ?? "" },
	});
	const report = useQuery({
		...reportOptions,
		enabled: comparisonId !== undefined,
		staleTime: 0,
		gcTime: 0,
		retry: false,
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
	useQueryReadRefusal(reportOptions.queryKey, report.isError, report.error);
	const change = useMutation({
		gcTime: 0,
		retry: false,
		onError: (err) => {
			if (unavailable(err) && comparisonId === undefined) {
				void list.refetch();
			}
		},
		mutationFn: async ({ send }: { pending: Pending; send: () => Promise<void> }) => send(),
	});
	const pending = change.isPending ? change.variables.pending : undefined;
	function choose() {
		setChosen(undefined);
		show(undefined);
		address?.onChange(undefined);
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
		unavailable(report.error) ||
		(comparisonId === undefined && unavailable(list.error)) ||
		(unavailable(change.error) && (chosen !== undefined || comparisonId !== undefined))
	) {
		return missing;
	}
	const { error } = change;
	const refusal = refusalFor(error);
	if (comparisonId !== undefined) {
		const load = queryLoadState(report);
		if (load.status !== "ready") {
			return load;
		}
		const { data } = report;
		if (!data) {
			return missing;
		}
		const cancel = (reviewId: string) => {
			change.mutate({
				pending: { cancel: reviewId },
				send: async () => {
					await cancelReview({ path: { workspaceSlug, reviewId }, throwOnError: true });
					await report.refetch();
				},
			});
		};
		const cancelling =
			typeof pending === "object" && "cancel" in pending ? pending.cancel : undefined;
		const tests = versions.flatMap((version) => {
			const test = data.tests.find((row) => row.practiceVersionId === version.versionId);
			return test ? [testView(workspaceSlug, version, test, cancel, cancelling, inDrawer)] : [];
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
	const cases = unavailable(error) ? [] : pageContents(loadedPages(list.data));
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
					const { data } = await savePracticeCase({ path, body, throwOnError: true });
					await list.refetch();
					done(data.caseRef);
				},
			}),
		onEditNote: (caseRef, note, done) =>
			change.mutate({
				pending: "note",
				send: async () => {
					await editPracticeCaseNote({
						path: { workspaceSlug, caseRef },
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
					await deletePracticeCase({ path: { workspaceSlug, caseRef }, throwOnError: true });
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
							address?.onChange(data.comparisonId);
						},
					}),
			},
		};
	}
	return { status: "ready", refusal, view: { kind: "cases", selection } };
}
