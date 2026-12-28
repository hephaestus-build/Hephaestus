import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";

import { listMyHomePlansOptions } from "@/api/@tanstack/react-query.gen";
import type { HomePlan } from "@/api/types.gen";
import { dateText, milestonesOf } from "@/areas/mentor/plans/own-plan";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { count } from "@/components/practice-vocabulary/feedback-text";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { pageHead } from "@/lib/page-title";
import { PlanStepLink, useSeenPlans } from "@/routes/-HomePlans";

export const Route = createFileRoute("/_authenticated/home/plans")({
	head: pageHead("All plans"),
	component: AllPlans,
});

const NO_PLANS: HomePlan[] = [];
const SECTIONS = [
	["RUNNING", "Running"],
	["FINISHED", "Finished"],
	["PAST", "Past"],
] as const;

function AllPlans() {
	const query = useQuery(listMyHomePlansOptions());
	const plans = query.isError ? NO_PLANS : (query.data?.plans ?? NO_PLANS);
	useSeenPlans(plans);
	return (
		<PageLayout width="focused">
			<PageHeader
				title="All plans"
				back={<PageBackLink render={<Link to="/home" />}>Home</PageBackLink>}
			/>
			{query.isPending && <Skeleton className="h-28 w-full" />}
			{query.isError && (
				<QueryErrorAlert
					title="Couldn’t load your plans"
					error={query.error}
					pending={query.isFetching}
					onRetry={() => {
						void query.refetch();
					}}
				/>
			)}
			{query.isSuccess &&
				query.data.unavailable.map(({ slug, name }) => (
					<p key={slug} className="text-sm">
						Couldn’t load plans for {name}.{" "}
						<Button
							variant="link"
							aria-label={`Retry loading plans for ${name}`}
							onClick={() => {
								void query.refetch();
							}}
						>
							Retry
						</Button>
					</p>
				))}
			{query.isSuccess && query.data.unavailable.length === 0 && plans.length === 0 && (
				<p className="text-sm text-muted-foreground">
					A workspace admin can publish a plan for you or your workspace.
				</p>
			)}
			{SECTIONS.map(([state, title]) => {
				const rows = plans.filter((row) => row.state === state);
				return (
					rows.length > 0 && (
						<Section key={state} title={title}>
							<ul className="divide-y rounded-lg border">
								{rows.map((row) => {
									const { name, goal, startsOn, endsOn } = row.plan.plan;
									const step = milestonesOf(row.plan).find(
										({ milestone }) => row.nextMilestone === milestone,
									);
									const done = row.plan.ownMilestones.filter((own) => own.status === "DONE").length;
									const leftOut = row.plan.ownMilestones.filter(
										(own) => own.status === "LEFT_OUT",
									).length;
									return (
										<li key={row.plan.id} className="space-y-1 p-3 text-sm">
											<div className="flex flex-wrap items-center gap-2">
												<PlanStepLink row={row} label={name ?? "Open plan"} />
												<span className="text-muted-foreground">{row.workspace.name}</span>
												{row.plan.homeNew && <Badge>New</Badge>}
												{!row.plan.inAudience && row.plan.youAreContact && (
													<Badge variant="outline">Plan contact</Badge>
												)}
											</div>
											{goal !== undefined && <p>{goal}</p>}
											{startsOn !== undefined && endsOn !== undefined && (
												<p className="text-muted-foreground">
													{dateText(startsOn)} to {dateText(endsOn)}
												</p>
											)}
											{step !== undefined && (
												<p className="text-muted-foreground">
													Next step · {dateText(step.date)} · {step.name}
												</p>
											)}
											{state === "FINISHED" && leftOut > 0 && (
												<p className="text-muted-foreground">
													{count(done, "step", "steps")} marked done · {leftOut} skipped
												</p>
											)}
											{row.plan.contactName !== undefined && !row.plan.youAreContact && (
												<p className="text-muted-foreground">
													Plan contact · {row.plan.contactName}
												</p>
											)}
										</li>
									);
								})}
							</ul>
						</Section>
					)
				);
			})}
		</PageLayout>
	);
}
