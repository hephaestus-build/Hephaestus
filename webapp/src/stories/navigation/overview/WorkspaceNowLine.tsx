import { cn } from "cn";
import {
	ArrowRightIcon,
	CircleCheckIcon,
	FlaskConicalIcon,
	MessagesSquareIcon,
	TrendingDownIcon,
} from "lucide-react";
import { Fragment, type ReactNode, useState } from "react";

import { Section } from "@/components/patterns/page/Section";
import type { ReviewQueue } from "./records";

import { Card, CardContent } from "@/components/ui/card";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { durationText, formatTime } from "@/lib/dates";
import { formatNumber, formatOptionalNumber } from "@/lib/numbers";

import { elapsedTime, stageTime } from "./review-flow";
import { reviewStatus, traffic } from "./ReviewFlow";
import { isRunning, WorkspaceNowDetails, type WorkspaceNowProps } from "./WorkspaceNow";

const plural = (count: number, one: string, many: string) =>
	`${formatNumber(count)} ${count === 1 ? one : many}`;

/** The four steps of a review in the words that fit a row. The opened view has the full names. */
const STEPS = [
	["WAITING", "Waiting"],
	["PREPARING", "Preparing"],
	["REVIEW", "Reviewing"],
	["FEEDBACK", "Feedback"],
] as const;

/** With these verdicts, the hours before say more than the moment. */
const UNDER_PRESSURE = new Set(["STALLED", "FALLING_BEHIND", "RECOVERING"]);

/**
 * What runs at this moment, in one row: the verdict, the reviews in each step and the other work. It
 * opens by itself when reviews stand still, fall behind or wait for a decision. The server decides
 * what counts as a delay.
 */
export function WorkspaceNowLine(now: WorkspaceNowProps) {
	return (
		<Section title="Now">
			{now.queue.status === "loading" && (
				<Skeleton className="h-14 w-full" role="status" aria-label="Loading the queue…" />
			)}
			{now.queue.status === "error" && <WorkspaceNowDetails {...now} />}
			{now.queue.status === "ready" && <Line now={now} queue={now.queue.queue} />}
		</Section>
	);
}

function verdictOf(queue: ReviewQueue, otherWork: number) {
	const flow = queue.profile?.flow;
	const status = reviewStatus(queue, traffic(flow?.pace ?? []));
	const calm = status.tone === "text-muted-foreground" && flow?.verdict !== "RECOVERING";
	const reviews = queue.running + queue.waiting;
	// Without an earlier time there is nothing that a review can be on time against.
	const measured = flow?.stages.every(({ amount, p90 }) => amount === 0 || p90 != null) ?? false;
	const Well = { Status: CircleCheckIcon, tone: "text-success" };
	if (flow?.holds.some(({ reason }) => reason === "MODEL") === true) {
		return { ...status, tone: "text-destructive", title: "No review model available" };
	}
	if (flow && flow.holds.length > 0) {
		return { ...status, tone: "text-destructive", title: "Reviews on hold" };
	}
	if (calm && reviews === 0 && flow) {
		return {
			...Well,
			title: otherWork === 0 ? "Nothing running or queued" : "No reviews running or queued",
		};
	}
	if (flow?.verdict === "STALLED" && queue.heldForBudget === 0) {
		// The two hours stand beside it.
		return { ...status, title: "No reviews are finishing" };
	}
	if (flow?.verdict === "RECOVERING" && queue.heldForBudget === 0) {
		// The wait is still long, but the queue shrinks: that asks for nothing.
		return { Status: TrendingDownIcon, tone: "text-success", title: "Reviews are catching up" };
	}
	return calm && measured ? { ...Well, title: "No queue issues detected" } : status;
}

function Line({ now, queue }: { now: WorkspaceNowProps; queue: ReviewQueue }) {
	const flow = queue.profile?.flow;
	const mentors =
		now.mentoring.status === "ready" ? now.mentoring.activity.active.filter(isRunning).length : 0;
	const tests =
		now.comparisons.status === "ready"
			? now.comparisons.comparisons.flatMap((group) => group.tests).filter(isRunning).length
			: 0;
	const { Status, tone, title } = verdictOf(queue, mentors + tests);
	const stopped =
		(flow?.holds.length ?? 0) > 0 ||
		queue.heldForBudget > 0 ||
		flow?.verdict === "STALLED" ||
		flow?.verdict === "FALLING_BEHIND";
	const stalled = flow?.verdict === "STALLED";
	const recovering = flow?.verdict === "RECOVERING";
	const [open, setOpen] = useState(stopped || queue.waiting > 0);
	const waiting = flow?.stages.find(({ name }) => name === "WAITING");
	const recent =
		flow && UNDER_PRESSURE.has(flow.verdict) ? traffic(flow.pace.slice(-2)) : undefined;
	return (
		<Collapsible open={open} onOpenChange={setOpen}>
			<Card size="sm">
				<CardContent className="@container">
					<CollapsibleSummary className="w-full items-start @4xl:items-center">
						<span className="grid min-w-0 flex-1 items-center gap-x-6 gap-y-3 font-normal tabular-nums @4xl:flex @4xl:flex-wrap">
							<span className="flex flex-wrap items-center gap-x-2">
								<Status aria-hidden className={cn("size-4 shrink-0", tone)} />
								<span className="font-semibold">{title}</span>
								{recovering && flow.drainSeconds != null && (
									<span className="text-xs text-muted-foreground">
										About {durationText(flow.drainSeconds)} to clear at this pace
									</span>
								)}
								{!open && !recovering && waiting?.delayed === true && queue.oldestWaitingSince && (
									<span className="text-xs text-muted-foreground">
										Longest wait {elapsedTime(queue.oldestWaitingSince, queue.asOf)}
										{waiting.p90 != null && `, usually under ${stageTime(waiting.p90)}`}
									</span>
								)}
							</span>
							{recent && (
								<span className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-muted-foreground">
									<span>Last 2 hours</span>
									<Hours count={recent.requested} label="requested" />
									<Hours count={recent.finished} label="finished" />
									<Hours count={recent.failed} label="failed" failure />
								</span>
							)}
							{/* The opened view has the same four steps with their times. */}
							{!open && (
								<span className="flex items-center justify-between gap-2 @max-4xl:max-w-sm @4xl:gap-3">
									{STEPS.map(([name, label], index) => {
										const stage = flow?.stages.find((step) => step.name === name);
										const amount = name === "WAITING" ? queue.waiting : stage?.amount;
										return (
											<Fragment key={name}>
												{index > 0 && (
													<ArrowRightIcon
														aria-hidden
														className="size-3 shrink-0 text-muted-foreground"
													/>
												)}
												<span
													className={cn(
														"flex items-baseline gap-x-1.5 text-muted-foreground @max-4xl:flex-col-reverse",
														stage?.delayed === true &&
															!recovering &&
															(stalled ? "text-destructive" : "text-warning"),
													)}
												>
													<span className="@max-4xl:text-xs">{label}</span>
													<span
														className={cn(
															"font-semibold",
															(amount ?? 0) > 0 &&
																(recovering || stage?.delayed !== true) &&
																"text-foreground",
														)}
													>
														{formatOptionalNumber(amount)}
													</span>
												</span>
											</Fragment>
										);
									})}
								</span>
							)}
							<span className="flex flex-1 flex-wrap items-center gap-x-4 gap-y-1 text-muted-foreground">
								{mentors > 0 && (
									<Fact icon={<MessagesSquareIcon aria-hidden />}>
										{plural(mentors, "mentoring run", "mentoring runs")}
									</Fact>
								)}
								{tests > 0 && (
									<Fact icon={<FlaskConicalIcon aria-hidden />}>
										{plural(tests, "workflow test", "workflow tests")}
									</Fact>
								)}
								<span className="ms-auto text-xs whitespace-nowrap @max-4xl:ms-0">
									Checked {formatTime(queue.asOf)}
								</span>
							</span>
						</span>
					</CollapsibleSummary>
				</CardContent>
			</Card>
			<CollapsibleContent>
				<div className="pt-4">
					<WorkspaceNowDetails {...now} headline={false} />
				</div>
			</CollapsibleContent>
		</Collapsible>
	);
}

function Hours({
	count,
	label,
	failure = false,
}: {
	count: number;
	label: string;
	failure?: boolean;
}) {
	return (
		<span className="whitespace-nowrap">
			<span
				className={cn(
					"font-semibold",
					count > 0 && (failure ? "text-destructive" : "text-foreground"),
				)}
			>
				{formatNumber(count)}
			</span>{" "}
			{label}
		</span>
	);
}

function Fact({ icon, children }: { icon: ReactNode; children: ReactNode }) {
	return (
		<span className="inline-flex items-center gap-1.5 whitespace-nowrap [&_svg]:size-3.5">
			{icon}
			{children}
		</span>
	);
}
