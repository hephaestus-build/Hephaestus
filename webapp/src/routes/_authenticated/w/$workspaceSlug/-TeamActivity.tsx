import { getRouteApi, Link } from "@tanstack/react-router";
import { lazy, Suspense } from "react";
import type { MemberWork, UserInfo } from "@/api/types.gen";
import { TeamReviews, teamReviews, ReviewCoverage } from "@/areas/work/activity/ReviewCoverage";
import { panelState } from "@/lib/panel-state";
import { useMemberReviews } from "./-use-member-reviews";
import { memberReviewLink } from "./-WorkReviews";

import { periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import { ActivityPeriodPicker } from "@/areas/work/activity/ActivityPeriodPicker";
import { ActivityWorkLog } from "@/areas/work/activity/ActivityWorkLog";
import { WorkspaceWeeklyActivity } from "@/areas/work/activity/WorkspaceWeeklyActivity";
import { useActivityWork } from "@/areas/work/hooks/use-activity";
import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";
import type { ProviderType } from "@/lib/provider/provider-terms";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/teams/$teamId");
const WorkspaceWorkHandoffs = lazy(async () => {
	const { WorkspaceWorkHandoffs: Component } = await import("./-WorkHandoffs");
	return { default: Component };
});

export function TeamActivity({
	workspaceSlug,
	teamId,
	providerType,
	reviewSubjects,
}: {
	workspaceSlug: string;
	teamId: number;
	providerType: ProviderType;
	reviewSubjects?: { members: readonly UserInfo[]; work: readonly MemberWork[] };
}) {
	const search = Route.useSearch();
	const navigate = Route.useNavigate();
	const period = periodFromSearch(search);
	const team = String(teamId);
	const scope = { workspaceSlug, period, team };
	const coverage = useMemberReviews(workspaceSlug, period, reviewSubjects !== undefined);
	const ids = new Set(reviewSubjects?.members.map((member) => member.id));
	const accounts = new Set(
		reviewSubjects?.work.filter((row) => ids.has(row.userId)).map((row) => row.accountId),
	);
	const work = useActivityWork({
		...scope,
		workspace: true,
		copy: { title: "Team work", providerType, people: true },
	});
	const personLink = ({ id }: { id: string | number }) => (
		<Link
			to="/w/$workspaceSlug/people/$personId"
			params={{ workspaceSlug, personId: `scm-${id}` }}
			search={{ ...periodSearch(period), team }}
		/>
	);
	return (
		<>
			<WorkspaceWeeklyActivity
				scope={scope}
				providerType={providerType}
				personLink={personLink}
				week={{
					day: search.week,
					onChange: (week) => {
						void navigate({
							search: (previous) => ({ ...previous, week }),
							replace: true,
							resetScroll: false,
						});
					},
				}}
				periodPicker={
					<ActivityPeriodPicker
						period={period}
						updating={work.status === "ready" && work.stale}
						onPeriodChange={(next) => {
							void navigate({
								search: (previous) => ({ ...previous, ...periodSearch(next), week: undefined }),
								replace: true,
								resetScroll: false,
							});
						}}
					/>
				}
				categoryLink={(activityCategory, label) => (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/work"
								params={{ workspaceSlug }}
								search={{
									...periodSearch(period),
									view: "workspace",
									list: "timeline",
									activityCategory,
									team,
								}}
							/>
						}
					>
						{label}
					</InlineLink>
				)}
			/>
			{reviewSubjects && accounts.size > 0 && (
				<Section title="Hephaestus reviews of members’ work">
					{coverage.isSuccess && (
						<TeamReviews
							reviewLink={memberReviewLink(workspaceSlug)}
							reviews={teamReviews(reviewSubjects.members, reviewSubjects.work, coverage.data)}
						/>
					)}
					<ReviewCoverage
						period={period}
						workspaceSlug={workspaceSlug}
						state={panelState(coverage, (members) => ({
							status: "ready" as const,
							members: members.filter((row) => accounts.has(row.account.id)),
						}))}
					/>
				</Section>
			)}
			<Section
				title="Recent work"
				actions={
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/work"
								params={{ workspaceSlug }}
								search={{ ...periodSearch(period), view: "workspace", list: "timeline", team }}
							/>
						}
					>
						Team timeline
					</InlineLink>
				}
			>
				<ActivityWorkLog
					workEvents={(item) => (
						<Suspense fallback={<p role="status">Loading shared work…</p>}>
							<WorkspaceWorkHandoffs
								item={item}
								scope={scope}
								providerType={providerType}
								personLink={personLink}
							/>
						</Suspense>
					)}
					state={
						work.status === "ready"
							? { ...work, items: work.items.slice(0, 4), hasMore: false }
							: work
					}
					providerType={providerType}
					personLink={personLink}
					subject={{ people: "several" }}
				/>
			</Section>
		</>
	);
}
