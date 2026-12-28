import { Link } from "@tanstack/react-router";
import { MessagesSquareIcon, FlaskConicalIcon } from "lucide-react";
import type {
	ActiveComparison,
	MentoringActivity,
	ReviewQueue,
	ReviewFlowRun,
} from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import type { ReviewQueueState } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
import { Skeleton } from "@/components/ui/skeleton";
import { formatDateTime } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import { elapsedTime } from "./review-flow";
import { ReviewFlow } from "./ReviewFlow";
import { delayLabel, WorkspaceRunRow } from "./WorkspaceRunRow";

export type MentoringState = PanelState<{ activity: MentoringActivity }>;
interface WorkspaceNowProps {
	workspaceSlug: string;
	queue: ReviewQueueState;
	mentoring: MentoringState;
	comparisons: PanelState<{ comparisons: ActiveComparison[] }>;
}

function Running({ queue }: { queue: ReviewQueue }) {
	const { profile } = queue;
	const stages = profile?.flow.stages ?? [];
	const runs: ReviewFlowRun[] =
		profile?.flow.active ??
		queue.head
			.filter((item) => item.status === "RUNNING")
			.map((item) => ({
				item,
				stage: item.operation === "MENTORING" ? "FEEDBACK" : "REVIEW",
				since: item.since,
			}));
	const rows = runs.filter((run) => {
		if (!profile || (queue.running <= 2 && profile.flow.verdict === "ACTIVE")) {
			return true;
		}
		const high = stages.find((s) => s.name === run.stage)?.p90;
		return (
			(run.item.attempt ?? 0) >= 3 ||
			(high != null && queue.asOf.getTime() - run.since.getTime() > high * 1000)
		);
	});
	if (rows.length === 0) {
		return null;
	}
	return (
		<ul className="@container divide-y" aria-label="running operations">
			{rows.map((run) => (
				<WorkspaceRunRow
					key={run.item.jobId}
					queue={queue}
					item={run.item}
					since={run.since}
					stage={stages.find((s) => s.name === run.stage)}
					openReview={(id) => <DetailStackLink entry={reviewLevel(id)} single />}
				/>
			))}
		</ul>
	);
}

function stateLabel({ state, hold }: { state: string; hold?: string | null }) {
	if (state === "QUEUED") {
		return delayLabel(hold) ?? "Waiting";
	}
	if (state === "LEASED" || state === "RUNNING") {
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
				{run.attempt != null && run.attempt > 1 && <span>Try {run.attempt}</span>}
				{run.tokens != null && <span>{run.tokens.toLocaleString()} tokens</span>}
				{"cost" in run && run.cost != null && <span>{formatCostUsd(run.cost)} so far</span>}
			</div>
		</li>
	);
}

function RunDialog({
	label,
	mentors,
	tests,
}: {
	label: "Mentoring" | "Calibration";
	mentors: MentoringActivity["active"];
	tests: ActiveComparison[];
}) {
	return (
		<Dialog>
			<InlineLink tone="prose" render={<DialogTrigger />}>
				{label}
			</InlineLink>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>
						{label === "Mentoring" ? "Mentoring runs" : "Calibration tests"}
					</DialogTitle>
					<DialogDescription>
						{label === "Mentoring"
							? "Usage includes model calls that have finished."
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

/** Live review traffic stays independent of the dates in Activity. A comparison counts once, even with multiple tests. */
export function WorkspaceNow({ workspaceSlug, queue, mentoring, comparisons }: WorkspaceNowProps) {
	const reviews = queue.status === "ready" ? queue.queue : undefined;
	const activity = mentoring.status === "ready" ? mentoring.activity : undefined;
	const tests = comparisons.status === "ready" ? comparisons.comparisons : undefined;
	const idle =
		reviews &&
		activity &&
		tests &&
		tests.length === 0 &&
		activity.active.length === 0 &&
		reviews.running + reviews.waiting + reviews.heldForBudget === 0 &&
		(reviews.profile?.flow.holds.length ?? 0) === 0 &&
		reviews.profile?.flow.pace.some((h) => h.finished + h.arrived + h.failed + h.other > 0) !==
			true;
	const mentors = activity?.active ?? [];
	const ops = [
		{
			label: "Mentoring" as const,
			Icon: MessagesSquareIcon,
			count: mentors.length,
			running: mentors.filter((run) => run.state === "LEASED").length,
			held: mentors.filter((run) => run.hold === "BUDGET").length,
		},
		{
			label: "Calibration" as const,
			Icon: FlaskConicalIcon,
			count: tests?.length ?? 0,
			running: tests?.filter((group) => group.running).length ?? 0,
			held:
				tests?.filter(
					(group) => !group.running && group.tests.some((test) => test.hold === "BUDGET"),
				).length ?? 0,
		},
	].filter((group) => group.count > 0);
	return (
		<Section title="Now">
			<div className="@container flex min-h-14 flex-col justify-center gap-4 text-sm tabular-nums">
				{idle === true && <p className="text-muted-foreground">No work running or waiting.</p>}
				{reviews && idle !== true && (
					<>
						<ReviewFlow queue={reviews} workspaceSlug={workspaceSlug} />
						<Running queue={reviews} />
					</>
				)}
				{ops.length > 0 && (
					<div className="space-y-2 not-first:border-t not-first:pt-3">
						{ops.map(({ label, Icon, count, running, held }) => (
							<div key={label} className="flex flex-wrap items-center gap-x-4 gap-y-1">
								<span className="inline-flex w-28 items-center gap-2 font-medium">
									<Icon className="size-4 text-muted-foreground" aria-hidden />
									<RunDialog label={label} mentors={mentors} tests={tests ?? []} />
								</span>
								{running > 0 && <span>{running} running</span>}
								{count > running + held && <span>{count - running - held} waiting</span>}
								{held > 0 && (
									<InlineLink
										tone="prose"
										render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
									>
										{held} on hold for budget
									</InlineLink>
								)}
								{label === "Mentoring" &&
									activity &&
									mentors.slice(0, 2).map((run, i) => (
										<span
											key={run.since.toISOString() + i}
											className="inline-flex min-w-0 items-baseline gap-2 wrap-anywhere"
										>
											<span>{mentorName(run)}</span>
											<span className="text-xs text-muted-foreground">
												{elapsedTime(run.since, activity.asOf)}
											</span>
										</span>
									))}
								{label === "Mentoring" && count > 2 && (
									<span className="text-xs text-muted-foreground">+{count - 2} more</span>
								)}
								{label === "Calibration" && tests?.length === 1 && (
									<span className="text-xs text-muted-foreground">
										{tests[0]?.tests.filter((test) => test.state === "COMPLETE").length} of{" "}
										{tests[0]?.tests.length} tests completed
									</span>
								)}
							</div>
						))}
					</div>
				)}
				{queue.status !== "ready" && <ReadStatus state={queue} name="the queue" />}
				{mentoring.status !== "ready" && <ReadStatus state={mentoring} name="mentoring" />}
				{comparisons.status !== "ready" && <ReadStatus state={comparisons} name="Calibration" />}
			</div>
		</Section>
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
