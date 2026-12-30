import { useInfiniteQuery, useMutation, useQueries } from "@tanstack/react-query";
import { Link, createFileRoute, useRouter } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";
import {
	listCalibrationReportsOptions,
	listPracticeCasesInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	calibrationAdopt,
	calibrationSetting,
	savePracticeCase,
	setPracticeCaseExpected,
	clearPracticeCaseExpected,
	calibrationEdit,
	calibrationTryVersion,
	calibrationWorkflow,
	calibrationOpen,
	calibrationResume,
	calibrationStop,
	calibrationSession,
	calibrationSteer,
} from "@/api/sdk.gen";
import type { TrialView, WorkflowView } from "@/api/types.gen";
import { outcome } from "@/areas/reviews/admin/workflows/run-history";
import { workflowGraph } from "@/areas/reviews/admin/workflows/workflow-graph";
import { WorkflowPage, type WorkflowTest } from "@/areas/reviews/admin/workflows/WorkflowPage";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { Field, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import { Select, SelectTrigger, SelectValue, SelectContent } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { refText } from "@/integrations/items/sentence";
import { formatDate } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import { workspaceAdminHead } from "@/lib/page-title";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/workflows/$workflow")({
	validateSearch: z.object({
		line: z.int().positive().optional(),
		guidance: z.boolean().optional(),
		version: z
			.string()
			.regex(/^[1-9][0-9]{0,17}$/u)
			.optional(),
	}),
	loaderDeps: ({ search }) => ({ version: search.version }),
	loader: async ({ params: { workspaceSlug, workflow }, deps: { version }, abortController }) => {
		const options = {
			path: { workspaceSlug },
			signal: abortController.signal,
			throwOnError: true,
		} as const;
		const { data: view } = await calibrationWorkflow({ ...options, body: { workflow, version } });
		const { active } = view;
		if (active === undefined || active === view.version) {
			return { view, original: undefined };
		}
		const { data } = await calibrationWorkflow({ ...options, body: { workflow, version: active } });
		return { view, original: data.files["workflow.ts"] };
	},
	gcTime: 0,
	head: workspaceAdminHead("Workflow"),
	component: WorkflowRoute,
});
function WorkflowRoute() {
	const { view, original } = Route.useLoaderData();
	const { workspaceSlug, workflow } = Route.useParams();
	return (
		<WorkspaceWorkflow
			key={JSON.stringify([workspaceSlug, workflow])}
			workspaceSlug={workspaceSlug}
			view={view}
			original={original}
		/>
	);
}

function TestRecord({ report, workspaceSlug }: { report: TrialView; workspaceSlug: string }) {
	const { run, review } = report;
	const reused = report.steps.filter((step) => step.state === "reused").length;
	return (
		<div className="space-y-1">
			<p>
				Cost {formatCostUsd(report.costUsd)} · {report.steps.length} steps · {reused} reused
			</p>
			{report.finding === "repaired" && <p>Confirmed fix</p>}
			{report.limits.length > 0 && <p>Incomplete test</p>}
			{(report.gains.length > 0 || report.regressions.length > 0) && (
				<p>
					{report.gains.length} improved · {report.regressions.length} regressed
				</p>
			)}
			<InlineLink
				render={
					<Link
						to="/w/$workspaceSlug/admin/runs/$reviewId/$run"
						params={{ workspaceSlug, reviewId: review, run }}
					/>
				}
			>
				Open run
			</InlineLink>
		</div>
	);
}
function answer(history: TrialView[], workspaceSlug: string) {
	const report = history[0];
	if (!report) {
		return;
	}
	const pair = report.pairs.length === 1 ? report.pairs[0] : undefined;

	const statuses = new Map([
		["RUNNING", "Running"],
		["QUEUED", "Queued"],
		["PENDING", "Waiting"],
		["FAILED", "Failed"],
		["CANCELLED", "Canceled"],
	]);
	return {
		outcome: report.limits.length === 0 ? outcome(pair?.after) : undefined,
		status: report.limits.length > 0 ? "Incomplete" : statuses.get(report.state),
		summary: pair?.afterSummary ?? undefined,
		activity: (
			<>
				<TestRecord report={report} workspaceSlug={workspaceSlug} />
				{history.length > 1 && (
					<Collapsible>
						<CollapsibleSummary>Earlier tests ({history.length - 1})</CollapsibleSummary>
						<CollapsibleContent>
							<ul className="divide-y">
								{history.slice(1).map((previous) => (
									<li className="py-2" key={previous.run}>
										<p>{previous.pairs[0]?.afterSummary}</p>
										<TestRecord report={previous} workspaceSlug={workspaceSlug} />
									</li>
								))}
							</ul>
						</CollapsibleContent>
					</Collapsible>
				)}
			</>
		),
	};
}
function WorkspaceWorkflow({
	workspaceSlug,
	view,
	original,
}: {
	workspaceSlug: string;
	view: WorkflowView;
	original?: string;
}) {
	const path = { workspaceSlug };
	const { line, guidance } = Route.useSearch();
	const { workflow } = view;
	const navigate = Route.useNavigate();
	const router = useRouter();
	const [testing, showTests] = useState(false);
	const [practice, choose] = useState<string>();
	const options = Object.entries(view.practices).map(([label, value]) => ({ label, value }));
	const practiceVersion =
		options.find((option) => option.value === practice)?.value ?? options[0]?.value;
	const saved = useInfiniteQuery({
		...listPracticeCasesInfiniteOptions({ path }),
		initialPageParam: { path },
		enabled: testing,
		getNextPageParam: nextCursorOf,
		gcTime: 0,
		staleTime: 0,
		retry: false,
	});
	const cases = saved.isError ? [] : loadedPages(saved.data).flatMap((page) => page.content);
	const [address, setAddress] = useState("");
	const changeCase = useMutation({
		gcTime: 0,
		mutationFn: async (change: { id: string; expected?: Outcome } | { url: string }) => {
			if ("url" in change) {
				const practiceChoice = options.find((option) => option.value === practiceVersion);
				if (!practiceChoice) {
					throw new Error("Missing practice");
				}
				await savePracticeCase({
					path,
					body: {
						trial: {
							itemUrl: change.url,
							practiceSlug: practiceChoice.label,
							practiceVersionId: practiceChoice.value,
						},
					},
					throwOnError: true,
				});
				return;
			}
			const request = { path: { workspaceSlug, caseRef: change.id }, throwOnError: true } as const;
			if (change.expected === undefined) {
				await clearPracticeCaseExpected(request);
			} else {
				await setPracticeCaseExpected({ ...request, body: { outcome: change.expected } });
			}
		},
		onSuccess: async (_, action) => {
			if ("url" in action) {
				setAddress("");
			}
			await saved.refetch();
			await router.invalidate();
		},
	});
	const adoptionStatus = view.setting.mode === "automatic" ? "On" : "Off";
	const [ids, selectCases] = useState<string[]>(() => view.setting.cases.map((item) => item.id));
	const [limit, setLimit] = useState<number | null>(view.setting.maxCostUsd ?? null);
	const [repair, requireRepair] = useState(view.setting.requireRepair);
	const criteria = cases.flatMap((item) =>
		item.expected !== null && ids.includes(item.caseRef)
			? [{ id: item.caseRef, expectationVersion: item.expected.expectationVersion }]
			: [],
	);
	const policy = useMutation({
		gcTime: 0,
		mutationFn: async (automatic: boolean) => {
			const { data } = await calibrationSetting({
				path,
				body: {
					workflow,
					revision: view.setting.revision,
					mode: automatic ? "automatic" : "manual",
					cases: automatic ? criteria : [],
					requireRepair: automatic && repair,
					maxCostUsd: automatic ? (limit ?? undefined) : undefined,
				},
				throwOnError: true,
			});
			if (data.state !== "saved") {
				throw new Error("Conflict");
			}
			await router.invalidate();
		},
	});
	const reports = useQueries({
		queries: cases.map((item) => ({
			...listCalibrationReportsOptions({
				path: { workspaceSlug, caseId: item.caseRef },
				query: { practiceVersion: practiceVersion ?? "" },
			}),
			enabled: testing && practiceVersion !== undefined,
			gcTime: 0,
			retry: false,
			refetchInterval: reviewRefetchInterval<TrialView[]>(
				(data) => data.some((report) => ["RUNNING", "QUEUED", "PENDING"].includes(report.state)),
				false,
			),
		})),
	});
	const tests = cases.map((item, index): WorkflowTest => {
		const query = reports[index];
		const list = query?.isError === true ? [] : (query?.data ?? []);
		const before = list.filter(
			(report) => report.version === view.active && report.mode === "full",
		);
		const after = list.filter((report) => report.version === view.draft && report.mode === "full");
		let unavailable = query?.isLoading === true ? "Loading results…" : undefined;
		if (practiceVersion === undefined) {
			unavailable = "This workflow has no practices.";
		}
		if (query?.isError === true) {
			unavailable = "We could not load these results.";
		}
		return {
			id: item.caseRef,
			title: refText(item.reference, "named"),
			expected: item.expected?.outcome,
			controls: (
				<Select<string>
					items={[
						...Object.entries(OUTCOME_DEFS).map(([value, definition]) => ({
							value,
							label: definition.label,
						})),
						{ label: "No expected answer", value: "none" },
					]}
					value={item.expected?.outcome ?? "none"}
					disabled={changeCase.isPending}
					onValueChange={(value) => {
						if (value !== null) {
							changeCase.mutate({ id: item.caseRef, expected: outcome(value) });
						}
					}}
				>
					<SelectTrigger
						aria-label="Expected answer"
						data-agent-confirm="Saves the expected answer of this case."
					>
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Expected answer" />
				</Select>
			),
			before: unavailable === undefined ? answer(before, workspaceSlug) : { status: unavailable },
			after: unavailable === undefined ? answer(after, workspaceSlug) : { status: unavailable },
			unavailable,
		};
	});
	const save = useMutation({
		gcTime: 0,
		mutationFn: async (source: string) => {
			const { data } = await calibrationEdit({
				path,
				body: {
					workflow,
					op: "write",
					draftRevision: view.draftRevision,
					expectedVersion: view.draft ?? undefined,
					files: { ...view.files, "workflow.ts": source },
					practices: view.practices,
				},
				throwOnError: true,
			});
			if (data.state !== "saved") {
				throw new Error("Conflict");
			}
			await navigate({ resetScroll: false, search: { version: data.draft ?? undefined } });
			await router.invalidate();
		},
	});
	const useVersion = useMutation({
		gcTime: 0,
		mutationFn: async (version: string) => {
			const runs = reports
				.flatMap((query) => query.data ?? [])
				.filter((report) => report.version === version)
				.map((report) => report.run);
			const { data } = await calibrationAdopt({
				path,
				body: {
					workflow,
					version,
					expectedActive: view.active ?? undefined,
					expectedSetting: view.setting.revision,
					practices: view.practices,
					runs,
				},
				throwOnError: true,
			});
			if (data.state !== "adopted") {
				throw new Error("Conflict");
			}
			await router.invalidate();
		},
	});
	const test = useMutation({
		gcTime: 0,
		mutationFn: async (caseId: string) => {
			if (practiceVersion === undefined) {
				return;
			}
			for (const version of new Set([view.active, view.draft])) {
				if (version === undefined) {
					continue;
				}
				await calibrationTryVersion({
					path,
					body: {
						workflow,
						version,
						mode: "full",
						practiceVersion,
						caseId,
						requestKey: crypto.randomUUID(),
					},
					throwOnError: true,
				});
			}
		},
		onSettled: async () => {
			await Promise.all(reports.map(async (query) => query.refetch()));
		},
	});
	const source = view.files["workflow.ts"];
	const { version } = view;
	if (source === undefined || version === undefined) {
		return <p>Source unavailable.</p>;
	}
	const graph = workflowGraph.safeParse(view.graph).data;
	let error: string | undefined;
	if (save.isError) {
		error = "We could not save the draft. Check the source and the latest version.";
	}
	if (useVersion.isError) {
		error = "We could not change the version in use. Check the current version and try again.";
	}
	if (changeCase.isError) {
		error = "We could not save this case or its expected answer.";
	}
	if (policy.isError) {
		error = "We could not save the conditions. Check the cases and the cost limit.";
	}
	if (test.isError) {
		error = "We could not start all tests. Check the latest runs before you try again.";
	}
	let testMessage: string | undefined;
	if (saved.isLoading) {
		testMessage = "Loading saved cases…";
	}
	if (saved.isError) {
		testMessage = "We could not load saved cases.";
	}
	return (
		<WorkflowPage
			initialLine={line}
			guidanceOpen={guidance}
			draftRevision={view.draftRevision}
			name={graph?.name ?? workflow}
			source={source}
			graph={graph}
			version={version}
			labels={new Map(view.versions.map((row) => [row.id, row.version]))}
			active={view.active ?? undefined}
			draft={view.draft ?? undefined}
			versions={view.versions.map((row) => row.id)}
			original={original}
			pending={save.isPending || useVersion.isPending || test.isPending}
			error={error}
			tests={tests}
			onTests={showTests}
			testMessage={testMessage}
			testControls={
				<>
					<div className="flex flex-wrap gap-3 py-3">
						{practiceVersion !== undefined && (
							<Select
								items={options}
								value={practiceVersion}
								onValueChange={(value) => choose(value ?? undefined)}
							>
								<SelectTrigger aria-label="Practice">
									<SelectValue />
								</SelectTrigger>
								<SelectContent aria-label="Practice" />
							</Select>
						)}
						{saved.hasNextPage && (
							<Button
								variant="outline"
								pending={saved.isFetchingNextPage}
								onClick={() => {
									void saved.fetchNextPage();
								}}
							>
								More cases
							</Button>
						)}
					</div>
					{practiceVersion !== undefined && (
						<form
							className="flex flex-wrap gap-2 py-2"
							onSubmit={(event) => {
								event.preventDefault();
								changeCase.mutate({ url: address.trim() });
							}}
						>
							<Input
								type="url"
								required
								aria-label="Link to work"
								placeholder="Link to a pull request, merge request or issue"
								value={address}
								disabled={changeCase.isPending}
								onChange={(event) => setAddress(event.target.value)}
							/>
							<Button variant="outline" type="submit" pending={changeCase.isPending}>
								Save case
							</Button>
						</form>
					)}
					<Collapsible>
						<CollapsibleSummary>
							Automatic adoption · {view.paused === undefined ? adoptionStatus : "Paused"}
						</CollapsibleSummary>
						<CollapsibleContent keepMounted>
							<div className="max-w-xl space-y-3 pb-4 text-sm">
								{view.paused != null && (
									<p role="status">
										Automatic adoption paused. Replace the unavailable or changed case.
									</p>
								)}
								<p>
									Use the draft automatically when it passes the selected cases within the cost
									limit. Choose up to 32 cases with expected answers.
								</p>
								<Select
									multiple
									items={tests
										.filter((item) => item.expected !== undefined)
										.map((item) => ({ label: item.title, value: item.id }))}
									value={ids}
									onValueChange={selectCases}
								>
									<SelectTrigger aria-label="Required cases">
										<SelectValue placeholder="Choose cases" />
									</SelectTrigger>
									<SelectContent aria-label="Required cases" />
								</Select>
								{ids.length > 0 && (
									<Button variant="ghost" onClick={() => selectCases([])}>
										Clear case selection
									</Button>
								)}
								<Field>
									<FieldLabel>Cost limit in USD</FieldLabel>
									<NumberInput step={0.01} value={limit} onValueChange={setLimit}>
										<NumberInputControl />
									</NumberInput>
								</Field>
								<Field>
									<FieldLabel className="flex items-center gap-2">
										<Checkbox checked={repair} onCheckedChange={requireRepair} />
										Require proof that the draft fixes the problem
									</FieldLabel>
								</Field>
								<Button
									disabled={
										ids.length === 0 ||
										criteria.length !== ids.length ||
										ids.length > 32 ||
										limit === null ||
										limit <= 0
									}
									pending={policy.isPending}
									onClick={() => policy.mutate(true)}
								>
									Save automatic adoption
								</Button>
								{view.setting.mode === "automatic" && (
									<Button
										variant="ghost"
										disabled={policy.isPending}
										onClick={() => policy.mutate(false)}
									>
										Turn off automatic adoption
									</Button>
								)}
							</div>
						</CollapsibleContent>
					</Collapsible>
				</>
			}
			history={
				<ul>
					{options.length > 0 && <li>Used by {options.map((item) => item.label).join(", ")}</li>}
					{view.setting.mode === "automatic" && (
						<li>Choosing a version here turns off automatic adoption.</li>
					)}
					{view.history.map((item) => (
						<li key={item.at.toISOString()}>
							Version {view.versions.find((row) => row.id === item.to)?.version ?? item.to} ·{" "}
							{formatDate(item.at)}
						</li>
					))}
				</ul>
			}
			onSave={async (sourceText) => save.mutateAsync(sourceText)}
			onSelect={(id) => {
				void navigate({ resetScroll: false, search: { version: id } });
			}}
			onUse={
				view.versions.some((item) => item.id === version && item.runnable)
					? () => useVersion.mutate(version)
					: undefined
			}
			onTest={(id) => test.mutate(id)}
			guidance={<Guidance workspaceSlug={workspaceSlug} workflow={workflow} />}
		/>
	);
}
function Guidance({ workspaceSlug, workflow }: { workspaceSlug: string; workflow: string }) {
	const [text, write] = useState("");
	const [id, setId] = useState<string>();
	const action = useMutation({
		gcTime: 0,
		mutationFn: async (kind: "open" | "stop" | "resume" | "say" | "refresh") => {
			const path = { workspaceSlug };
			if (id === undefined) {
				const response = await calibrationOpen({
					path,
					body: { workflow, requestKey: crypto.randomUUID() },
					throwOnError: true,
				});
				return response.data;
			}
			const options = { path, body: { sessionId: id }, throwOnError: true } as const;
			if (kind === "stop") {
				const response = await calibrationStop(options);
				return response.data;
			}
			if (kind === "resume") {
				const response = await calibrationResume(options);
				return response.data;
			}
			if (kind === "say") {
				const response = await calibrationSteer({
					...options,
					body: { sessionId: id, text, requestKey: crypto.randomUUID() },
				});
				return response.data;
			}
			const response = await calibrationSession(options);
			return response.data;
		},
		onSuccess: (data, kind) => {
			setId(data.sessionId);
			if (kind === "say") {
				write("");
			}
		},
	});
	return (
		<div className="space-y-3 text-sm wrap-anywhere">
			{action.isError && <p role="alert">We could not update this conversation.</p>}
			{id === undefined ? (
				<Button pending={action.isPending} onClick={() => action.mutate("open")}>
					Start conversation
				</Button>
			) : (
				<>
					{action.data?.messages.map((message) => (
						<p key={message.position}>{message.text}</p>
					))}
					<Textarea
						aria-label="Message"
						value={text}
						maxLength={16_384}
						onChange={(event) => write(event.target.value)}
					/>
					<div className="flex flex-wrap gap-2">
						<Button
							disabled={text.trim() === "" || action.isPending}
							onClick={() => action.mutate("say")}
						>
							Send
						</Button>
						<Button
							variant="outline"
							disabled={action.isPending}
							onClick={() => action.mutate("refresh")}
						>
							Refresh
						</Button>
						<Button
							variant="outline"
							disabled={action.isPending}
							onClick={() => action.mutate(action.data?.state === "stopped" ? "resume" : "stop")}
						>
							{action.data?.state === "stopped" ? "Resume" : "Stop"}
						</Button>
					</div>
				</>
			)}
		</div>
	);
}
