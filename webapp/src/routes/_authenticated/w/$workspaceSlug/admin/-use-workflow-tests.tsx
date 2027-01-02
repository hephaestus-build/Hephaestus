import { useInfiniteQuery, useMutation, useQueries } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useState } from "react";

import type {
	About,
	Expectation,
	RunTests,
	TestReport,
	TestSide as TestSideView,
} from "@/api/types.gen";
import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { refText } from "@/domain/items/ladder";
import { outcome } from "@/domain/reviews/run-state";
import { formatDate } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import { AddTestCaseDialog } from "@/modules/evaluation/runs/calibration/AddTestCaseDialog";
import type { ExpectedAnswer } from "@/modules/evaluation/runs/calibration/ExpectedAnswerForm";
import { TestCaseLevel } from "@/modules/evaluation/runs/calibration/TestCaseLevel";
import type {
	TEST_LEVEL_KIND,
	TestSide,
	WorkflowTestRow,
} from "@/modules/evaluation/runs/calibration/workflow-tests";
import {
	testCasePages,
	testReportOptions,
	estimateTests,
	startTests,
	saveTrialCase,
	removeTrialCase,
	changeExpectation,
} from "@/modules/evaluation/runs/calibration/workflow-tests-cache";
import { WorkflowTests } from "@/modules/evaluation/runs/calibration/WorkflowTests";
import { reviewRefetchInterval } from "@/modules/reviews/review/shared/review-refetch-interval";
import { aboutRoleLabel } from "@/modules/reviews/workflows/about-role-labels";
import { loadedPages } from "@/runtime/tanstack-query/list-pages";

/** One request to run tests takes at most 32 test cases. */
const RUN_SIZE = 32;
const ACTIVE = new Set(["RUNNING", "QUEUED", "PENDING"]);

function levelOf(caseId: string, practiceVersion: string) {
	return `${caseId}~${practiceVersion}`;
}

function answerOf(expectation: Expectation | undefined): ExpectedAnswer {
	return { expected: outcome(expectation?.expected), reason: expectation?.why ?? "" };
}

function aboutText(about: About | null | undefined) {
	return about == null ? undefined : aboutRoleLabel(about.role);
}

function isActive(side: TestSideView | null | undefined) {
	return side != null && ACTIVE.has(side.state);
}

export interface WorkflowTestsOptions {
	workspaceSlug: string;
	workflow: string;
	/** The tested version, by its id. */
	version: string;
	/** The tested version, as "Version 4". */
	versionLabel: string;
	/** The version in use, by its id. */
	active?: string;
	/** False when tests of this version cannot start, such as a draft with an error. */
	runnable: boolean;
	/** The practices that the workflow checks: the slug as label and the id of the version in use as value. */
	practices: readonly { value: string; label: string }[];
	/** The open levels of the page. */
	stack: DetailStackEntry<typeof TEST_LEVEL_KIND>[];
	/** False until the admin opens the tab, so that another tab reads nothing. */
	enabled: boolean;
}

/**
 * The tab "Tests" of a workflow: its test cases, the newest test of each beside the expected answer,
 * and the level of one test case. `runs` are the tests of this version, as the proof that a version in use needs.
 */
export function useWorkflowTests({
	workspaceSlug,
	workflow,
	version,
	versionLabel,
	active,
	runnable,
	practices,
	stack,
	enabled,
}: WorkflowTestsOptions) {
	const compareWith = active === version ? undefined : active;
	const stackControls = useDetailStack();
	const [adding, setAdding] = useState<"save" | "live" | null>(null);
	const [removing, setRemoving] = useState<{ id: string; title: string } | null>(null);
	// What this page learned from a write, so that the form shows it before the list is read again.
	const [written, setWritten] = useState<{ level: string; expectation: Expectation }>();
	const [conflict, setConflict] = useState<{
		level: string;
		theirs: Expectation;
		read: Expectation | undefined;
	}>();

	const saved = useInfiniteQuery({
		...testCasePages(workspaceSlug),
		enabled,
	});
	const pages = loadedPages(saved.data);
	const cases = pages.flatMap((page) => page.content);
	const reports = useQueries({
		queries: pages.map((page) => ({
			...testReportOptions(workspaceSlug, {
				workflow,
				version,
				compareWith,
				cases: page.content.map((item) => item.id),
			}),
			enabled: enabled && page.content.length > 0,
			refetchInterval: reviewRefetchInterval<TestReport>(
				(data) => data.rows.some((row) => isActive(row.comparison) || isActive(row.tested)),
				false,
			),
		})),
	});
	const refresh = async () => {
		await saved.refetch();
		await Promise.all(reports.map(async (query) => query.refetch()));
	};

	const estimate = useMutation({
		gcTime: 0,
		mutationFn: async (requests: RunTests[]) => {
			const costs = await estimateTests(workspaceSlug, requests);
			const prices = costs.map((cost) => (cost == null ? "unknown" : formatCostUsd(cost)));
			return { requests, prices };
		},
	});
	const planCases = () => {
		const requests: RunTests[] = [];
		for (let start = 0; start < cases.length; start += RUN_SIZE) {
			requests.push({
				workflow,
				version,
				compareWith,
				cases: cases.slice(start, start + RUN_SIZE).map((item) => item.id),
				requestKey: crypto.randomUUID(),
			});
		}
		estimate.mutate(requests);
	};
	const run = useMutation({
		gcTime: 0,
		mutationFn: async (requests: RunTests[]) => startTests(workspaceSlug, requests),
		onSettled: refresh,
	});
	const add = useMutation({
		gcTime: 0,
		mutationFn: async ({ url, practice }: { url: string; practice: string }) => {
			const chosen = practices.find((option) => option.value === practice);
			if (!chosen) {
				throw new Error("Missing practice");
			}
			await saveTrialCase(workspaceSlug, url, chosen.label, chosen.value);
		},
		onSuccess: async () => {
			setAdding(null);
			await refresh();
		},
	});
	const remove = useMutation({
		gcTime: 0,
		mutationFn: async (caseId: string) => {
			await removeTrialCase(workspaceSlug, caseId);
		},
		onSuccess: async () => {
			stackControls.close(0);
			await refresh();
		},
	});
	const decide = useMutation({
		gcTime: 0,
		mutationFn: async (change: {
			level: string;
			caseId: string;
			practiceVersion: string;
			answer: ExpectedAnswer;
			read: Expectation | undefined;
			revision: number;
		}) =>
			changeExpectation(workspaceSlug, change.caseId, {
				practiceVersion: change.practiceVersion,
				expected: change.answer.expected,
				why: change.answer.reason,
				revision: change.revision,
			}),
		onSuccess: async (data, change) => {
			const { expectation } = data;
			if (expectation == null) {
				return;
			}
			if (data.state === "saved") {
				setConflict(undefined);
				setWritten({ level: change.level, expectation });
				await refresh();
			} else {
				setConflict({ level: change.level, theirs: expectation, read: change.read });
			}
		},
	});

	const rows = reports.flatMap((query) => query.data?.rows ?? []);
	const titles = new Map(cases.map((item) => [item.id, refText(item.reference, "named")]));
	const open = (side: TestSideView | null | undefined): TestSide | undefined =>
		side == null
			? undefined
			: {
					running: ACTIVE.has(side.state),
					outcome: outcome(side.outcome),
					summary: side.summary ?? undefined,
					incomplete: side.limits.length > 0,
					open: (
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/admin/runs/$reviewId/$run"
									params={{ workspaceSlug, reviewId: side.review, run: side.run }}
								/>
							}
						>
							Open run
						</InlineLink>
					),
				};
	const shown = rows.map((row): WorkflowTestRow => ({
		id: [row.caseId, row.practiceVersion, row.about?.account, row.about?.role].join("~"),
		level: levelOf(row.caseId, row.practiceVersion),
		testCase: titles.get(row.caseId) ?? "Test case",
		practice: row.practice,
		about: aboutText(row.about),
		expected: outcome(row.expectation?.expected),
		inUse: open(row.comparison),
		tested: open(row.tested),
		reading: row.reading,
	}));
	const comparing = compareWith !== undefined;
	const loading = enabled && (saved.isLoading || reports.some((query) => query.isLoading));
	const failed = saved.isError ? saved : reports.find((query) => query.isError);
	const pathAt = levelPathAt(stack, { pageLabel: "Tests", labelOf: () => "Test case" });

	let testError: string | undefined;
	if (estimate.isError && !estimate.variables[0]?.item) {
		testError = "We could not estimate the cost. No tests started.";
	} else if (run.isError && !run.variables[0]?.item) {
		testError = "We could not start all tests. Check the latest runs before you try again.";
	}
	let addError: string | undefined;
	if (adding === "live") {
		if (estimate.isError) {
			addError = "Check the link and your access to this work.";
		}
	} else if (add.isError) {
		addError = "We could not save this work. Check the link and your access to the work.";
	}
	const addControl = (
		<>
			{saved.hasNextPage && (
				<Button
					variant="outline"
					pending={saved.isFetchingNextPage}
					onClick={() => {
						void saved.fetchNextPage();
					}}
				>
					More test cases
				</Button>
			)}
			{runnable && practices.length > 0 && (
				<Button
					variant="outline"
					disabled={estimate.isPending || run.isPending}
					onClick={() => setAdding("live")}
				>
					Test one item
				</Button>
			)}
			{practices.length > 0 && (
				<Button variant="outline" onClick={() => setAdding("save")}>
					Add test case
				</Button>
			)}
		</>
	);

	const content = (
		<>
			{failed ? (
				<QueryErrorAlert
					title="We could not load the tests"
					error={failed.error}
					pending={failed.isFetching}
					onRetry={() => {
						void refresh();
					}}
				/>
			) : (
				<WorkflowTests
					state={loading ? "loading" : "ready"}
					rows={shown}
					version={versionLabel}
					comparing={comparing}
					estimating={estimate.isPending}
					running={
						run.isPending ||
						shown.some((row) => row.inUse?.running === true || row.tested?.running === true)
					}
					refused={run.data?.refused.map((refusal) => ({
						id: [refusal.caseId, refusal.practice, refusal.version].join("~"),
						testCase: titles.get(refusal.caseId) ?? "Test case",
						practice: refusal.practice,
						reason: refusal.reason,
					}))}
					error={testError}
					addTestCase={addControl}
					onRun={runnable && cases.length > 0 ? planCases : undefined}
				/>
			)}
			{run.data?.items.map((item) => (
				<p key={item.review}>
					<InlineLink
						render={
							<ReviewLink workspaceSlug={workspaceSlug} reviewId={item.review} view="workspace" />
						}
					>
						{item.version === version ? "Open test" : "Open test of the version in use"}
					</InlineLink>
				</p>
			))}
			{run.isError && run.variables[0]?.item && (
				<p role="alert">
					We could not start all tests. Check the latest runs before you try again.
				</p>
			)}
			<AddTestCaseDialog
				open={adding !== null}
				live={adding === "live"}
				onOpenChange={(next) => {
					if (!next) {
						setAdding(null);
						add.reset();
						estimate.reset();
					}
				}}
				practices={practices}
				pending={adding === "live" ? estimate.isPending : add.isPending}
				error={addError}
				onAdd={(testCase) => {
					if (adding === "save") {
						add.mutate(testCase);
						return;
					}
					const chosen = practices.find((option) => option.value === testCase.practice);
					if (!chosen) {
						return;
					}
					estimate.mutate(
						[
							{
								workflow,
								version,
								compareWith,
								cases: [],
								requestKey: crypto.randomUUID(),
								item: { practiceSlug: chosen.label, itemUrl: testCase.url },
							},
						],
						{ onSuccess: () => setAdding(null) },
					);
				}}
			/>
			<ConfirmDialog
				subject={estimate.data ?? null}
				title={() => "Run these tests?"}
				description={({ prices }) =>
					prices.length === 1
						? `Estimated cost: ${prices.join("")}. The tests post nothing.`
						: `Estimated cost for each group of up to ${RUN_SIZE} test cases: ${prices.join(", ")}. The tests post nothing.`
				}
				confirmLabel="Start tests"
				confirmVariant="default"
				onConfirm={({ requests }) => run.mutate(requests)}
				onClose={() => estimate.reset()}
			/>
			<ConfirmDialog
				subject={removing}
				title={(subject) => `Delete the test case “${subject.title}”?`}
				description="This deletes the saved copy of the work and every expected answer of this test case. The runs of its tests stay."
				confirmLabel="Delete test case"
				onConfirm={(subject) => remove.mutate(subject.id)}
				onClose={() => setRemoving(null)}
			/>
			<DetailDrawerStack stack={stack} onClose={stackControls.close}>
				{(entry, level) => {
					const separator = entry.id.indexOf("~");
					const caseId = entry.id.slice(0, separator);
					const practiceVersion = entry.id.slice(separator + 1);
					const testCase = cases.find((item) => item.id === caseId);
					const practice = practices.find((option) => option.value === practiceVersion);
					if (testCase === undefined || practice === undefined) {
						return (
							<>
								<LevelHeader nested={level.nested} path={pathAt(level)} current="Test case" />
								<DrawerBody>
									<p role="status">
										{loading ? "Loading the test case…" : "We could not find this test case."}
									</p>
								</DrawerBody>
							</>
						);
					}
					const listed = testCase.expectations.find(
						(expectation) => expectation.practice === practice.label && expectation.about == null,
					);
					const known =
						written?.level === entry.id && written.expectation.revision >= (listed?.revision ?? 0)
							? written.expectation
							: listed;
					const held = conflict?.level === entry.id ? conflict : undefined;
					// A conflict keeps the answer that this admin read, so that the draft beside it stays.
					const read = held ? held.read : known;
					const title = refText(testCase.reference, "named");
					return (
						<TestCaseLevel
							nested={level.nested}
							path={pathAt(level)}
							testCase={title}
							practice={practice.label}
							description={`Saved ${formatDate(testCase.capturedAt)}`}
							limitations={testCase.limitations}
							formKey={`${entry.id}~${read?.revision ?? 0}`}
							form={{
								answer: answerOf(read),
								conflict: held ? answerOf(held.theirs) : undefined,
								pending: decide.isPending,
								error: decide.isError ? "We could not save the expected answer." : undefined,
								onSave: (answer) =>
									decide.mutate({
										level: entry.id,
										caseId,
										practiceVersion,
										answer,
										read,
										revision: held ? held.theirs.revision : (read?.revision ?? 0),
									}),
								onUseSaved: held
									? () => {
											setWritten({ level: entry.id, expectation: held.theirs });
											setConflict(undefined);
										}
									: undefined,
							}}
							version={versionLabel}
							comparing={comparing}
							checks={shown
								.filter((row) => row.level === entry.id)
								.map(({ id, about, inUse, tested, reading }) => ({
									id,
									about,
									inUse,
									tested,
									reading,
								}))}
							remove={
								<Button
									variant="outline"
									pending={remove.isPending}
									onClick={() => setRemoving({ id: caseId, title })}
								>
									Delete test case
								</Button>
							}
						/>
					);
				}}
			</DetailDrawerStack>
		</>
	);

	return {
		content,
		runs: [...new Set(rows.flatMap((row) => (row.tested ? [row.tested.run] : [])))],
	};
}
