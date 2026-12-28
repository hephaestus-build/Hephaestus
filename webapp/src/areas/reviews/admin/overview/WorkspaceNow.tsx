import { Link } from "@tanstack/react-router";
import { MessagesSquareIcon, FlaskConicalIcon } from "lucide-react";
import type {
	ActiveComparison,
	MentoringActivity,
	ReviewQueue,
	ReviewFlowRun,
} from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import type { ReviewQueueState } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { elapsedTime } from "@/lib/review-flow";
import { ReviewFlow } from "./ReviewFlow";
import { delayLabel, WorkspaceRunRow } from "./WorkspaceRunRow";

export type MentoringState = PanelState<{ activity: MentoringActivity }>;
interface WorkspaceNowProps {
	workspaceSlug: string;
	queue: ReviewQueueState;
	mentoring: MentoringState;
	comparisons: PanelState<{ comparisons: ActiveComparison[] }>;
}

function Running({ queue, workspaceSlug }: { queue: ReviewQueue; workspaceSlug: string }) {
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
	const unusual = runs.filter((run) => {
		const high = stages.find((s) => s.name === run.stage)?.p90;
		return (
			(run.item.attempt ?? 0) >= 3 ||
			(high != null && queue.asOf.getTime() - run.since.getTime() > high * 1000)
		);
	});
	const many = queue.running > 5;
	const rows = many ? unusual : runs;
	const delayed = queue.head.find(
		(item) => item.delayReason != null && !item.heldForBudget && item.status === "QUEUED",
	);
	const next = profile?.next ?? [];
	const showWaiting = queue.waiting > 0 && profile?.flow.verdict !== "STALLED";
	const compact = rows.length === 0 && queue.running > 0;
	const queueLink = (state: "HELD" | "WAITING" | "RUNNING", label: string) => (
		<InlineLink
			size="sm"
			tone="action"
			render={
				<ReviewListLink
					workspaceSlug={workspaceSlug}
					destination={{ list: "reviews", search: { queueState: state } }}
				/>
			}
		>
			{label}
		</InlineLink>
	);
	return (
		<>
			{rows.length > 0 && (
				<div className="space-y-1">
					<div className="flex items-center justify-between gap-2 text-xs">
						<h4 className="font-medium">{queue.running.toLocaleString()} running</h4>
						{queue.running > rows.length ? queueLink("RUNNING", "Open running reviews") : null}
					</div>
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
				</div>
			)}
			{(compact || showWaiting || delayed !== undefined || next.length > 0) && (
				<div className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-xs">
					{compact && (
						<>
							<h4 className="font-medium">{queue.running.toLocaleString()} running</h4>
							{queueLink("RUNNING", "Open running reviews")}
						</>
					)}
					{!profile && showWaiting && <span>{queue.waiting.toLocaleString()} waiting</span>}
					{delayed && <span className="text-warning">{delayLabel(delayed.delayReason)}</span>}
					{next.length > 0 && (
						<div className="flex flex-wrap items-baseline gap-2">
							<span className="text-muted-foreground">Next up</span>
							{next.map(({ jobId, item, reviewId }) => {
								const Icon = reviewedWorkIcon(item.kind, item.provider ?? undefined);
								return (
									<InlineLink
										key={jobId}
										tone="action"
										size="sm"
										title={item.title ?? item.label}
										render={<DetailStackLink entry={reviewLevel(reviewId)} single />}
									>
										<Icon aria-hidden className="size-3.5" />
										{item.label}
										{item.title != null && <span className="sr-only">{item.title}</span>}
									</InlineLink>
								);
							})}
						</div>
					)}
					{showWaiting && queueLink("WAITING", "Open waiting reviews")}
				</div>
			)}
			{queue.heldForBudget > 0 && (
				<div className="flex flex-wrap items-center gap-3 text-sm">
					{queueLink(
						"HELD",
						queue.heldForBudget === 1
							? "1 review on hold"
							: `${queue.heldForBudget} reviews on hold`,
					)}
					<span>Waiting for budget</span>
					<InlineLink
						size="sm"
						tone="action"
						render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
					>
						Check budget
					</InlineLink>
				</div>
			)}
		</>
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
			label: "Mentoring",
			Icon: MessagesSquareIcon,
			count: mentors.length,
			running: mentors.filter((run) => run.state === "LEASED").length,
			held: mentors.filter((run) => run.hold === "BUDGET").length,
		},
		{
			label: "Calibration",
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
						<Running queue={reviews} workspaceSlug={workspaceSlug} />
					</>
				)}
				{ops.length > 0 && (
					<div className="space-y-2 border-t pt-3">
						{ops.map(({ label, Icon, count, running, held }) => (
							<div key={label} className="flex flex-wrap items-center gap-x-4 gap-y-1">
								<span className="inline-flex w-28 items-center gap-2 font-medium">
									<Icon className="size-4 text-muted-foreground" aria-hidden />
									{label}
								</span>
								{running > 0 && <span>{running} running</span>}
								{count > running + held && <span>{count - running - held} waiting</span>}
								{held > 0 && (
									<InlineLink
										tone="action"
										render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
									>
										{held} on hold for budget
									</InlineLink>
								)}
								{label === "Mentoring" &&
									activity &&
									count <= 4 &&
									mentors.map((run, i) => (
										<span
											key={run.since.toISOString() + i}
											className="inline-flex items-baseline gap-2"
										>
											<span>{run.participant ?? "Mentor support"}</span>
											<span className="text-xs text-muted-foreground">
												{elapsedTime(run.since, activity.asOf)}
											</span>
										</span>
									))}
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
