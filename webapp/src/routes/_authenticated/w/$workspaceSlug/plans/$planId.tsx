import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { z } from "zod";

import {
	completeOwnMilestoneMutation,
	getOwnMentoringPlanOptions,
	leaveMentoringPlanContactMutation,
	listMyHomePlansQueryKey,
	markOwnPlanSeenMutation,
	setOwnMilestoneMutation,
	undoOwnMilestoneCompletionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { OwnMentoringPlan } from "@/api/types.gen";
import { MoveMilestoneDialog } from "@/areas/mentor/plans/MoveMilestoneDialog";
import { dateText, milestonesOf, nextMilestone } from "@/areas/mentor/plans/own-plan";
import { PlanMilestoneDates, planCalendarDay } from "@/areas/mentor/plans/PlanMilestoneDates";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { pageHead } from "@/lib/page-title";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/plans/$planId")({
	validateSearch: z.object({ step: z.string().max(64).optional().catch(undefined) }),
	head: pageHead("Mentoring plan"),
	remountDeps: ({ params }) => params,
	component: PlanRoute,
});

const onError = (error: unknown) =>
	toast.error(problemDetailOf(error, "We could not save your change. Try again."));

function PlanRoute() {
	const path = Route.useParams();
	const { chromeWorkspace } = useActiveWorkspaceSlug();
	const today = new Date(useNow());
	const { step } = Route.useSearch();
	const [moving, setMoving] = useState<string>();
	const [leaving, setLeaving] = useState(false);
	const client = useQueryClient();
	const options = getOwnMentoringPlanOptions({ path });
	const query = useQuery(options);
	const plan = query.isError ? undefined : query.data;
	useEffect(() => {
		if (
			step !== undefined &&
			plan?.ownMilestones.some(({ milestone }) => milestone === step) === true
		) {
			document.getElementById(step)?.scrollIntoView({ block: "nearest" });
		}
	}, [plan, step]);
	const markSeen = useMutation(markOwnPlanSeenMutation()).mutateAsync;
	useEffect(() => {
		if (plan?.homeNew !== true) {
			return;
		}
		void markSeen({ path: { ...path, version: plan.publishedVersion } })
			.then(async () => client.invalidateQueries({ queryKey: listMyHomePlansQueryKey() }))
			.catch(() => undefined);
	}, [client, markSeen, path, plan?.homeNew, plan?.publishedVersion]);
	const refresh = async (changed: OwnMentoringPlan) => {
		await client.cancelQueries({ queryKey: options.queryKey });
		client.setQueryData(options.queryKey, changed);
		await client.invalidateQueries({ queryKey: listMyHomePlansQueryKey() });
	};
	const done = useMutation({ ...completeOwnMilestoneMutation(), onSuccess: refresh, onError });
	const undo = useMutation({
		...undoOwnMilestoneCompletionMutation(),
		onSuccess: refresh,
		onError,
	});
	const change = useMutation({
		...setOwnMilestoneMutation(),
		onSuccess: async (changed) => {
			setMoving(undefined);
			await refresh(changed);
		},
		onError,
	});
	const leave = useMutation({
		...leaveMentoringPlanContactMutation(),
		onSuccess: async () => {
			setLeaving(false);
			await query.refetch();
			await client.invalidateQueries({ queryKey: listMyHomePlansQueryKey() });
		},
		onError,
	});
	const steps = plan ? milestonesOf(plan) : [];
	const active = steps.find(({ milestone }) => moving === milestone) ?? null;
	const first = plan?.plan.startsOn;
	const last = plan?.plan.endsOn;
	const timeZone = plan?.plan.timeZone ?? "UTC";
	const next = nextMilestone(steps);
	const dates = [
		first,
		last,
		...steps.flatMap(({ date, planDate, doneAt }) => [
			date,
			planDate,
			doneAt === undefined ? undefined : planCalendarDay(doneAt, timeZone),
		]),
	]
		.filter(hasText)
		.sort();
	const start = dates[0];
	const end = dates.at(-1);
	const range =
		steps.length > 1 && start !== undefined && end !== undefined ? { start, end } : undefined;
	return (
		<PageLayout width="focused">
			<PageHeader
				title={plan?.plan.name ?? "Mentoring plan"}
				back={<PageBackLink render={<Link to="/home/plans" />}>All plans</PageBackLink>}
				description={
					hasText(first) && hasText(last)
						? [chromeWorkspace?.displayName, `${dateText(first)} to ${dateText(last)}`, timeZone]
								.filter(hasText)
								.join(" · ")
						: undefined
				}
			/>
			{query.isPending && <Skeleton className="h-28 w-full" />}
			{query.isError && (
				<QueryErrorAlert
					title="We could not open this plan"
					error={query.error}
					pending={query.isFetching}
					onRetry={() => {
						void query.refetch();
					}}
				/>
			)}
			{plan && (
				<>
					{hasText(plan.plan.goal) && (
						<p className="text-sm whitespace-pre-wrap">{plan.plan.goal}</p>
					)}
					{hasText(plan.contactName) && (
						<p className="text-sm">Person to ask: {plan.contactName}</p>
					)}
					{plan.youAreContact &&
						(leaving ? (
							<div className="space-y-2 rounded-md border p-3 text-sm">
								<p>Your name disappears from this plan. A workspace admin can add you again.</p>
								{!plan.inAudience && (
									<p>You lose access to this plan when you take your name off.</p>
								)}
								<Button
									variant="outline"
									pending={leave.isPending}
									onClick={() => leave.mutate({ path })}
								>
									Take my name off
								</Button>
								<Button variant="ghost" onClick={() => setLeaving(false)}>
									Cancel
								</Button>
							</div>
						) : (
							<Button variant="outline" onClick={() => setLeaving(true)}>
								Take my name off
							</Button>
						))}
					{plan.inAudience && (
						<Section title="Steps" description="Only you can see your changes.">
							<ul className="divide-y rounded-lg border">
								{steps.map((own) => {
									const target = { ...path, milestone: own.milestone };
									const stamped = own.doneAt;
									return (
										<li
											key={own.milestone}
											id={own.milestone}
											className={`space-y-2 p-3 text-sm ${step === own.milestone ? "bg-muted" : ""}`}
										>
											<div className="flex flex-wrap items-center gap-2">
												<p className="font-medium">{own.name}</p>
												{own.milestone === next?.milestone && (
													<Badge variant="outline">Next step</Badge>
												)}
												{own.status === "DONE" && <Badge variant="outline">Done</Badge>}
												{own.status === "LEFT_OUT" && <Badge variant="muted">Left out</Badge>}
											</div>
											<PlanMilestoneDates
												milestone={own}
												range={range}
												today={today}
												timeZone={timeZone}
											/>
											<div className="flex flex-wrap gap-2">
												{own.status === "OPEN" && (
													<>
														<Button
															size="sm"
															pending={done.isPending}
															aria-label={`Done: ${own.name}`}
															onClick={() => done.mutate({ path: target })}
														>
															Done
														</Button>
														<Button
															size="sm"
															variant="outline"
															onClick={() => {
																change.reset();
																setMoving(own.milestone);
															}}
														>
															Change date
														</Button>
														{own.daysLater > 0 && (
															<Button
																size="sm"
																variant="ghost"
																pending={change.isPending}
																onClick={() => {
																	change.mutate({
																		path: target,
																		body: { status: "OPEN", daysLater: 0 },
																	});
																}}
															>
																Use plan date
															</Button>
														)}
														<Button
															size="sm"
															variant="ghost"
															pending={change.isPending}
															onClick={() =>
																change.mutate({
																	path: target,
																	body: { status: "LEFT_OUT", daysLater: own.daysLater },
																})
															}
														>
															Leave out
														</Button>
													</>
												)}
												{own.status === "DONE" && stamped && (
													<Button
														size="sm"
														variant="ghost"
														pending={undo.isPending}
														onClick={() =>
															undo.mutate({ path: target, query: { doneAt: stamped } })
														}
													>
														Undo
													</Button>
												)}
												{own.status === "LEFT_OUT" && (
													<Button
														size="sm"
														variant="ghost"
														pending={change.isPending}
														onClick={() =>
															change.mutate({
																path: target,
																body: { status: "OPEN", daysLater: own.daysLater },
															})
														}
													>
														Put back
													</Button>
												)}
											</div>
										</li>
									);
								})}
							</ul>
						</Section>
					)}
					<MoveMilestoneDialog
						milestone={active}
						pending={change.isPending}
						error={change.error}
						onSave={(daysLater) => {
							if (active) {
								change.mutate({
									path: { ...path, milestone: active.milestone },
									body: { status: "OPEN", daysLater },
								});
							}
						}}
						onClose={() => setMoving(undefined)}
					/>
				</>
			)}
		</PageLayout>
	);
}
