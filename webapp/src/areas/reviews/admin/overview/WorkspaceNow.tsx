import { Link } from "@tanstack/react-router";
import { MessagesSquareIcon, FlaskConicalIcon } from "lucide-react";
import type {
	ActiveComparison,
	MentoringActivity,
	ReviewFlowRun,
	ReviewQueue,
} from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import type { ReviewQueueState } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import {
	Dialog,
	DialogTrigger,
	DialogHeader,
	DialogContent,
	DialogBody,
	DialogTitle,
	DialogDescription,
} from "@/components/ui/dialog";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Popover,
	PopoverTrigger,
	PopoverContent,
	PopoverTitle,
	PopoverDescription,
} from "@/components/ui/popover";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDateTime } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

import { longerThanUsual, nextReview, oldestWaiting } from "./review-flow";
import { ReviewFlow } from "./ReviewFlow";
import { delayLabel, WorkspaceRunRow, RunLine } from "./WorkspaceRunRow";

export type MentoringState = PanelState<{ activity: MentoringActivity }>;
export interface WorkspaceNowProps {
	workspaceSlug: string;
	queue: ReviewQueueState;
	mentoring: MentoringState;
	comparisons: PanelState<{ comparisons: ActiveComparison[] }>;
}

export function isRunning({ state }: { state: string }) {
	return state === "LEASED" || state === "RUNNING";
}

function stateLabel({ state, hold }: { state: string; hold?: string | null }) {
	if (state === "QUEUED") {
		return delayLabel(hold) ?? "Waiting";
	}
	if (isRunning({ state })) {
		return "Running";
	}
	if (state === "COMPLETE") {
		return "Completed";
	}
	return state.charAt(0) + state.slice(1).toLowerCase();
}

function mentorName(run: MentoringActivity["active"][number]) {
	return run.participant ?? (run.operation === "FEEDBACK" ? "After a review" : "Mentor reply");
}

function RunDetails({
	run,
}: {
	run: MentoringActivity["active"][number] | ActiveComparison["tests"][number];
}) {
	return (
		<li className="space-y-1 py-3 text-sm wrap-anywhere tabular-nums">
			<div className="flex flex-wrap justify-between gap-x-4 gap-y-1">
				<span className="font-medium">
					{"since" in run ? mentorName(run) : (run.models ?? "Practice test")}
				</span>
				<span>{stateLabel(run)}</span>
			</div>
			<div className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground">
				{"since" in run ? (
					<>
						<span>Since {formatDateTime(run.since)}</span>
						{run.models != null && <span>{run.models}</span>}
					</>
				) : (
					<span>Requested {formatDateTime(run.startedAt)}</span>
				)}
				{run.attempt != null && run.attempt > 1 && <span>Attempt {run.attempt}</span>}
				{run.tokens != null && <span>{run.tokens.toLocaleString()} tokens</span>}
				{"cost" in run && run.cost != null && <span>{formatCostUsd(run.cost)} so far</span>}
			</div>
		</li>
	);
}

function RunDialog({
	label,
	children,
	mentors,
	tests,
}: {
	label: "Mentoring" | "Calibration";
	children: string;
	mentors: MentoringActivity["active"];
	tests: ActiveComparison[];
}) {
	return (
		<Dialog>
			<InlineLink tone="count" render={<DialogTrigger />}>
				{children}
			</InlineLink>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>
						{label === "Mentoring" ? "Mentoring runs" : "Calibration tests"}
					</DialogTitle>
					<DialogDescription>
						{label === "Mentoring"
							? "Usage includes completed model calls only."
							: "These tests use saved work. They do not send feedback or change live results."}
					</DialogDescription>
				</DialogHeader>
				<DialogBody>
					{label === "Mentoring" ? (
						<ul className="divide-y">
							{mentors.map((run, i) => (
								<RunDetails key={run.since.toISOString() + i} run={run} />
							))}
						</ul>
					) : (
						tests.map((group, i) => (
							<section className="space-y-1 py-2" key={group.comparisonId}>
								<h3 className="text-sm font-semibold">
									{group.tests.length > 1 ? "Version comparison" : "Saved case"}
									{tests.length > 1 && ` · ${i + 1}`}
								</h3>
								<ul className="divide-y">
									{group.tests.map((test, j) => (
										<RunDetails key={test.startedAt.toISOString() + j} run={test} />
									))}
								</ul>
							</section>
						))
					)}
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}

function QueueFooter({
	workspaceSlug,
	reviews,
	mentors,
	groups,
}: {
	workspaceSlug: string;
	reviews: number;
	mentors: MentoringActivity["active"];
	groups: ActiveComparison[];
}) {
	if (reviews + mentors.length + groups.length === 0) {
		return null;
	}
	const runningMentors = mentors.filter(isRunning).length;
	const runningGroups = groups.filter((group) => group.running).length;
	const allRunning = runningMentors === mentors.length && runningGroups === groups.length;
	const activeTests = groups.flatMap((group) => group.tests).filter(isRunning);
	return (
		<CardFooter>
			<div className="text-xs text-pretty text-muted-foreground">
				{reviews > 0 && (
					<>
						<InlineLink
							tone="count"
							render={
								<ReviewListLink
									workspaceSlug={workspaceSlug}
									destination={{ list: "reviews", search: { queueState: "RUNNING" } }}
								/>
							}
						>
							{formatNumber(reviews)} {reviews === 1 ? "review" : "reviews"}
							{!allRunning && " running"}
						</InlineLink>
						{(mentors.length > 0 || groups.length > 0) && ", "}
					</>
				)}
				{mentors.length > 0 && (
					<>
						<RunDialog label="Mentoring" mentors={mentors} tests={groups}>
							{`${mentors.length} mentoring ${mentors.length === 1 ? "run" : "runs"}`}
						</RunDialog>
						{!allRunning && ` (${runningMentors} running)`}
						{groups.length > 0 && ", "}
					</>
				)}
				{groups.length > 0 && (
					<>
						<RunDialog label="Calibration" mentors={mentors} tests={groups}>
							{allRunning
								? `${activeTests.length} Calibration ${activeTests.length === 1 ? "test" : "tests"}`
								: `${groups.length} Calibration ${groups.length === 1 ? "comparison" : "comparisons"}`}
						</RunDialog>
						{!allRunning && ` (${runningGroups} running)`}
					</>
				)}
				{allRunning && " running"}
			</div>
		</CardFooter>
	);
}

function reviewRows(queue: ReviewQueue) {
	const stages = queue.profile?.flow.stages ?? [];
	const active: ReviewFlowRun[] =
		queue.profile?.flow.active ??
		queue.head
			.filter((item) => item.status === "RUNNING" && item.operation !== "CALIBRATION")
			.map((item) => ({
				item,
				stage: item.operation === "MENTORING" ? "FEEDBACK" : "REVIEW",
				since: item.since,
			}));
	const waiting = new Map(
		[...queue.head, ...(queue.profile?.next ?? [])]
			.filter(
				(item) =>
					item.status === "QUEUED" && !item.heldForBudget && item.operation !== "CALIBRATION",
			)
			.map((item) => [item.jobId, item]),
	);
	const queued = Array.from(waiting.values(), (item) => ({
		item,
		stage: "WAITING",
		since: item.since,
	}));
	return [...active, ...queued].map(({ item, since, stage }) => {
		const timing = stages.find((s) => s.name === stage);
		return {
			since,
			running: item.status === "RUNNING",
			over: longerThanUsual(since, queue.asOf, timing?.p90),
			row: (
				<WorkspaceRunRow
					key={item.jobId}
					queue={queue}
					item={item}
					since={since}
					stage={timing}
					openReview={(id) => <DetailStackLink entry={reviewLevel(id)} single />}
				/>
			),
		};
	});
}

export function WorkspaceNow(props: WorkspaceNowProps) {
	return (
		<Section title="Now">
			<WorkspaceNowDetails {...props} />
		</Section>
	);
}

/** Live review traffic stays independent of the dates in Activity. A comparison counts once, even with multiple tests. */
export function WorkspaceNowDetails({
	workspaceSlug,
	queue,
	mentoring,
	comparisons,
	headline = true,
}: WorkspaceNowProps & { headline?: boolean }) {
	const reviews = queue.status === "ready" ? queue.queue : undefined;
	const activity = mentoring.status === "ready" ? mentoring.activity : undefined;
	const tests = comparisons.status === "ready" ? comparisons.comparisons : undefined;
	const mentors = activity?.active ?? [];
	const groups = tests ?? [];
	const rows = reviews ? reviewRows(reviews) : [];
	const mentorRows = mentors.map((run, i) => ({
		since: run.since,
		running: isRunning(run),
		over: false,
		row: (
			<RunLine
				key={run.since.toISOString() + i}
				step={run.state === "QUEUED" ? `Mentoring · ${stateLabel(run)}` : "Mentoring"}
				since={run.since}
				asOf={activity?.asOf}
				attempt={run.attempt}
			>
				<MessagesSquareIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
				<span>{mentorName(run)}</span>
			</RunLine>
		),
	}));
	const testRows = groups.map((group) => {
		const completed = group.tests.filter((test) => test.state === "COMPLETE").length;
		const models = [
			...new Set(group.tests.map((test) => test.models).filter((name) => name != null)),
		];
		const label = group.tests.length > 1 ? "Version comparison" : "Saved case";
		return {
			since: group.startedAt,
			running: group.running,
			over: false,
			row: (
				<RunLine
					key={group.comparisonId}
					step={`Calibration, ${completed} of ${group.tests.length}${group.running ? "" : " · Waiting"}`}
					since={group.startedAt}
					asOf={reviews?.asOf ?? activity?.asOf}
				>
					<FlaskConicalIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
					<span className="line-clamp-2">{models.length > 1 ? models.join(" vs. ") : label}</span>
				</RunLine>
			),
		};
	});
	const ranked = [...rows, ...mentorRows, ...testRows].sort(
		(a, b) =>
			Number(b.over) - Number(a.over) ||
			Number(b.running) - Number(a.running) ||
			a.since.getTime() - b.since.getTime(),
	);
	const visible = ranked.slice(0, 5);
	const running = ranked.find((entry) => entry.running);
	if (running && !visible.includes(running)) {
		visible[visible.length - 1] = running;
	}
	const total = (reviews?.running ?? 0) + (reviews?.waiting ?? 0) + mentors.length + groups.length;
	const oldest = reviews && oldestWaiting(reviews);
	const next = reviews && nextReview(reviews);
	const held =
		mentors.filter((run) => run.hold === "BUDGET").length +
		groups.filter((group) => !group.running && group.tests.some((test) => test.hold === "BUDGET"))
			.length;
	const otherWorkIdle =
		activity != null && tests != null && groups.length === 0 && mentors.length === 0;
	let selection = running ? "longest runs first" : "longest waits first";
	if (visible[0]?.over === true) {
		selection = "delays first";
	}
	const runs =
		visible.length > 0 || (reviews?.running ?? 0) > 0 ? (
			<Card size="sm">
				<CardHeader>
					<div className="flex flex-wrap items-baseline justify-between gap-2">
						<CardTitle render={<h3>Work queue</h3>} />
						{visible.length > 0 && total > visible.length && (
							<Popover>
								<InlineLink size="xs" tone="prose" render={<PopoverTrigger />}>
									{visible.length} of {formatNumber(total)}, {selection}
								</InlineLink>
								<PopoverContent align="start">
									<PopoverTitle>How the queue is sorted</PopoverTitle>
									<PopoverDescription>
										Reviews taking longer than usual appear first, followed by work in progress and
										then the longest waits. One row is reserved for work in progress when available.
									</PopoverDescription>
									{oldest && (
										<InlineLink
											tone="prose"
											render={<DetailStackLink entry={reviewLevel(oldest.reviewId)} single />}
										>
											Longest wait · {oldest.item.label}
										</InlineLink>
									)}
									{next && (
										<InlineLink
											tone="prose"
											render={<DetailStackLink entry={reviewLevel(next.reviewId)} single />}
										>
											Next up · {next.item.label}
										</InlineLink>
									)}
								</PopoverContent>
							</Popover>
						)}
					</div>
					{held > 0 && (
						<InlineLink
							tone="prose"
							render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
						>
							{held} on hold for budget
						</InlineLink>
					)}
				</CardHeader>
				<CardContent className="@container flex flex-1 flex-col">
					{visible.length > 0 ? (
						<>
							<div className="mb-1 grid grid-cols-[minmax(0,1fr)_10rem_6rem_6rem] gap-3 text-xs text-muted-foreground @max-2xl:hidden">
								<span>Work</span>
								<span>Stage</span>
								<span className="text-right">Elapsed</span>
								<span className="text-right">Usually under</span>
							</div>
							<ul aria-label="Work queue" className="grid flex-1 auto-rows-fr divide-y">
								{visible.map((entry) => entry.row)}
							</ul>
						</>
					) : (
						<p className="text-muted-foreground">Review details unavailable.</p>
					)}
				</CardContent>
				<QueueFooter
					workspaceSlug={workspaceSlug}
					reviews={reviews?.running ?? 0}
					mentors={mentors}
					groups={groups}
				/>
			</Card>
		) : null;
	return (
		<div className="@container grid min-h-14 gap-4 text-sm tabular-nums">
			{reviews ? (
				<ReviewFlow
					workspaceSlug={workspaceSlug}
					queue={reviews}
					runs={runs}
					otherWorkIdle={otherWorkIdle}
					compact={visible.length < 3}
					headline={headline}
				/>
			) : (
				runs
			)}
			{queue.status !== "ready" && <ReadStatus state={queue} name="the queue" />}
			{mentoring.status !== "ready" && <ReadStatus state={mentoring} name="mentoring" />}
			{comparisons.status !== "ready" && <ReadStatus state={comparisons} name="Calibration" />}
		</div>
	);
}
function ReadStatus({ state, name }: { state: PanelState<never>; name: string }) {
	return state.status === "loading" ? (
		<Skeleton className="h-6 w-40" role="status" aria-label={`Loading ${name}`} />
	) : (
		<QueryErrorAlert
			title={`We could not load ${name}`}
			error={state.error}
			pending={state.pending}
			onRetry={state.onRetry}
		/>
	);
}
