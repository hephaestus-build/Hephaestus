import { useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { type ReactNode, useState } from "react";
import {
	listPracticeCasesInfiniteOptions,
	listPracticeCasesOptions,
	getPracticeComparisonMatrixOptions,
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
import { PracticeTestMatrix } from "@/areas/practices/admin/practices/PracticeTestMatrix";
import { useCalibrationClock } from "@/areas/practices/admin/practices/use-calibration-clock";
import {
	WorkspaceCalibrationLevel,
	type WorkspaceCalibrationLevelProps,
} from "@/areas/practices/admin/practices/WorkspaceCalibrationLevel";
import type { WorkspaceSavedCasesProps } from "@/areas/practices/admin/practices/WorkspaceSavedCases";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { reviewStopReasonSentence } from "@/components/practice-vocabulary/review-status-defs";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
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
): VersionTest {
	const { reviewId, state } = test;
	const open = state === "queued" || state === "running";
	return {
		...test,
		title,
		name,
		reason: reason === undefined ? undefined : reasonText(reason),
		steps: state === "queued" ? undefined : <CalibrationSteps path={{ workspaceSlug, reviewId }} />,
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
	practiceId,
	workPicker,
	work,
	workspaceSlug,
	versions,
	path,
	comparison,
}: {
	workspaceSlug: string;
	practiceId: string;
	versions: WorkspaceSavedCasesProps["versions"];
	path?: LevelPath;
	comparison?: CalibrationAddress;
	work?: WorkspaceSavedCasesProps["work"];
	workPicker?: WorkspaceCalibrationLevelProps["workPicker"];
}) {
	const state = useCalibration(workspaceSlug, versions, comparison, work, practiceId);
	return (
		<WorkspaceCalibrationLevel
			workPicker={workPicker}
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
		? "This saved work is unavailable. Choose work you can open."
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
	address: CalibrationAddress | undefined,
	work: WorkspaceSavedCasesProps["work"],
	practiceId: string,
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
			return test ? [testView(workspaceSlug, version, test, cancel, cancelling)] : [];
		});
		if (
			tests.length !== versions.length ||
			data.tests.length !== versions.length ||
			(chosen && chosen.caseRef !== data.saved.caseRef)
		) {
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
		: pageContents(loadedPages(list.data)).filter((saved) => saved.practiceId === practiceId);
	const selection: WorkspaceSavedCasesProps = {
		work,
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
		if (planned.length !== versions.length || chosen.plan.versions.length !== versions.length) {
			return missing;
		}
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

export function SavedComparisons({
	workspaceSlug,
	practiceId,
	versions,
	actions,
	onBack,
}: {
	workspaceSlug: string;
	practiceId: string;
	versions: WorkspaceSavedCasesProps["versions"];
	actions?: ReactNode;
	onBack: () => void;
}) {
	const path = { workspaceSlug };
	const [cursors, setCursors] = useState<string[]>([]);
	const cursor = cursors.at(-1);
	const options = listPracticeCasesOptions({ path, query: { cursor, size: 25 } });
	const list = useQuery({
		...options,
		staleTime: 0,
		gcTime: 0,
		retry: false,
		refetchInterval: 15_000,
	});
	useQueryReadRefusal(options.queryKey, list.isError, list.error);
	const saved = list.data?.content.filter((row) => row.practiceId === practiceId) ?? [];
	const now = useCalibrationClock(saved.map((row) => row.expiresAt));
	const cases = saved.filter((row) => row.expiresAt.getTime() > now);
	const next = list.data?.nextCursor;
	const params = getPracticeComparisonMatrixOptions({
		path,
		query: {
			practiceId,
			caseRefs: cases.map((row) => row.caseRef),
			practiceVersionIds: versions.map((v) => v.versionId),
		},
	});
	const matrix = useQuery({
		...params,
		enabled: cases.length > 0 && list.isSuccess && list.isFetchedAfterMount,
		staleTime: 0,
		gcTime: 0,
		retry: false,
		refetchInterval: ({ state }) =>
			state.data?.rows.some((row) =>
				row.tests.some((test) => test.state === "queued" || test.state === "running"),
			) === true
				? 3000
				: 15_000,
	});
	useQueryReadRefusal(params.queryKey, matrix.isError, matrix.error);
	const cancel = useMutation({
		gcTime: 0,
		retry: false,
		mutationFn: async (reviewId: string) => {
			await cancelReview({ path: { workspaceSlug, reviewId }, throwOnError: true });
		},
		onSettled: async () => {
			await matrix.refetch();
		},
	});
	function content() {
		const error = list.error ?? matrix.error;
		if (unavailable(error) || unavailable(cancel.error)) {
			return <p>This saved work is unavailable. Choose work you can open.</p>;
		}
		if (error) {
			const failed = list.isError ? list : matrix;
			return (
				<QueryErrorAlert
					title="We could not load the comparisons"
					error={error}
					pending={failed.isFetching}
					onRetry={() => {
						void failed.refetch();
					}}
				/>
			);
		}
		if (!list.isFetchedAfterMount || list.isPending) {
			return <Skeleton className="h-48 w-full" />;
		}
		if (cases.length === 0) {
			return <p>No saved cases for this practice on this page.</p>;
		}
		if (!matrix.isFetchedAfterMount || !matrix.data) {
			return <Skeleton className="h-48 w-full" />;
		}
		const { data } = matrix;
		const reports = cases.map((item) => {
			const row = data.rows.find((entry) => entry.caseRef === item.caseRef);
			const tests = versions.map((version) => {
				const test = row?.tests.find((value) => value.practiceVersionId === version.versionId);
				if (!test) {
					return { title: version.title, name: version.name, state: "untested" };
				}
				return testView(
					workspaceSlug,
					version,
					test,
					(id) => cancel.mutate(id),
					cancel.isPending ? cancel.variables : undefined,
				);
			});
			return { saved: item, workTitle: row?.workTitle, expected: row?.expected, tests };
		});
		return (
			<PracticeTestMatrix
				key={cursor ?? "first"}
				reports={reports}
				totals={data.totals}
				actions={actions}
			/>
		);
	}
	return (
		<div className="space-y-4" data-agent-hidden="">
			<div className="flex flex-wrap items-center gap-3">
				<Button variant="ghost" onClick={onBack}>
					Back to comparison setup
				</Button>
				<h2 className="font-semibold">Latest tests by saved case</h2>
			</div>
			{cancel.isError && !unavailable(cancel.error) && (
				<Alert variant="destructive">
					<AlertDescription>{problemDetailOf(cancel.error)}</AlertDescription>
				</Alert>
			)}
			{content()}
			<div className="flex gap-2">
				{cursor !== undefined && (
					<Button variant="outline" onClick={() => setCursors(cursors.slice(0, -1))}>
						Newer saved cases
					</Button>
				)}
				{next !== undefined && (
					<Button variant="outline" onClick={() => setCursors([...cursors, next])}>
						Older saved cases
					</Button>
				)}
			</div>
		</div>
	);
}
