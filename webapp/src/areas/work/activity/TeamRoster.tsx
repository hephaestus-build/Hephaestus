import { Link } from "@tanstack/react-router";
import { useState, type ReactElement } from "react";
import type { ActivityPeople, MemberWork, TeamInfo } from "@/api/types.gen";
import { periodSearch } from "@/areas/work/activity/activity-period";
import { contributionWeekRows } from "@/areas/work/activity/activity-tally";
import { ACTIVITY_TONES } from "@/areas/work/activity/activity-tones";
import {
	ActivityPeriodPicker,
	type ActivityPeriodPickerProps,
} from "@/areas/work/activity/ActivityPeriodPicker";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Skeleton } from "@/components/ui/skeleton";
import { Toggle } from "@/components/ui/toggle";
import { useNow } from "@/hooks/use-now";
import { formatDate, formatDateTime, timeAgo } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { teamScope, teamWaits } from "@/lib/team-work";
import {
	ReviewCoverage,
	TeamReviews,
	teamReviews,
	type ReviewCoverageState,
} from "./ReviewCoverage";

interface TeamRosterProps extends ActivityPeriodPickerProps {
	workspaceSlug: string;
	reviewLink: (id: string) => ReactElement;
	teams: readonly TeamInfo[];
	activity: PanelState<{ people: ActivityPeople }>;
	coverage?: ReviewCoverageState;
	open: PanelState<{ work: readonly MemberWork[] }>;
	search: string;
	onSearch: (search: string) => void;
}

export function TeamRoster({
	workspaceSlug,
	reviewLink,
	teams,
	activity,
	open,
	coverage,
	search,
	onSearch,
	...picker
}: TeamRosterProps) {
	const now = useNow();
	const people = activity.status === "ready" ? activity.people : undefined;
	const byActor = new Map(people?.people.map((actor) => [actor.person.id, actor]));
	const work = open.status === "ready" ? open.work : [];
	const byMember = new Map(work.map((row) => [row.userId, row.work]));
	const rows = teams
		.filter((team) => team.name.toLowerCase().includes(search.trim().toLowerCase()))
		.sort((a, b) => a.name.localeCompare(b.name))
		.map((team) => {
			const members = team.members.flatMap((member) => byActor.get(member.id) ?? []);
			const weeks = new Map<number, number>();
			for (const member of members) {
				for (const { start, contributions } of member.weeks) {
					weeks.set(start.getTime(), (weeks.get(start.getTime()) ?? 0) + contributions);
				}
			}
			const series = people
				? contributionWeekRows(
						Array.from(weeks, ([start, contributions]) => ({
							start: new Date(start),
							contributions,
						})),
						people,
					)
				: [];
			const latest = members
				.filter((person) => person.lastWork)
				.sort(
					(a, b) =>
						(b.lastWork?.occurredAt.getTime() ?? 0) - (a.lastWork?.occurredAt.getTime() ?? 0),
				)[0];
			const scope = teamScope(team, teams);
			const waiting = teamWaits(scope.members, work, scope.repositories);
			return {
				team,
				members,
				series,
				latest,
				waiting,
				unavailable:
					scope.members.length > 0 &&
					scope.members.every((member) => byMember.get(member.id) == null),
				partial: scope.members.some((member) => byMember.get(member.id)?.hasMore === true),
			};
		});
	const scaleMax = Math.max(
		0,
		...rows.map(({ series }) => Math.max(0, ...series.map((row) => row.count))),
	);
	const [selected, setSelected] = useState<{ team: number; start: number }>();
	const columns = coverage
		? "grid gap-3 xl:grid-cols-[minmax(9rem,1fr)_minmax(10rem,1fr)_minmax(8rem,0.8fr)_minmax(10rem,1.3fr)_minmax(8rem,0.8fr)] xl:gap-6"
		: "grid gap-3 xl:grid-cols-[minmax(10rem,1fr)_minmax(12rem,1fr)_minmax(9rem,0.8fr)_minmax(12rem,1.4fr)] xl:gap-6";
	return (
		<div className="space-y-4">
			<div className="flex flex-wrap items-center justify-between gap-3">
				<SearchInput
					className="w-full sm:w-64"
					aria-label="Search teams"
					placeholder="Search teams…"
					value={search}
					onChange={(event) => onSearch(event.target.value)}
				/>
				<ActivityPeriodPicker {...picker} />
			</div>
			{activity.status === "error" && (
				<QueryErrorAlert title="Couldn’t load team activity" {...activity} />
			)}
			{open.status === "error" && <QueryErrorAlert title="Couldn’t load open work" {...open} />}
			{coverage && (
				<ReviewCoverage period={picker.period} workspaceSlug={workspaceSlug} state={coverage} />
			)}
			{rows.length === 0 ? (
				<p className="text-sm text-muted-foreground">No teams match your search</p>
			) : (
				<>
					<div className={`${columns} text-sm text-muted-foreground max-xl:hidden`}>
						<span>Team</span>
						<span>Members’ contributions by week</span>
						<span>Awaiting review</span>
						<span>Last activity</span>
						{coverage && <span>Hephaestus reviews</span>}
					</div>
					<ul className="divide-y border-y">
						{rows.map(({ team, members, series, latest, waiting, partial, unavailable }) => {
							const params = { workspaceSlug, teamId: String(team.id) };
							const start =
								selected !== undefined && selected.team === team.id ? selected.start : undefined;
							const last = latest?.lastWork;
							const oldest = partial ? undefined : waiting[0]?.item.openedAt;
							const total = series.reduce((sum, row) => sum + row.count, 0);
							const parent = teams.find((item) => item.id === team.parentId);
							return (
								<li key={team.id} className="py-4 text-sm">
									<div className={`${columns} items-center`}>
										<div className="min-w-0 space-y-1">
											{parent && <p className="text-xs text-muted-foreground">{parent.name}</p>}
											<PeopleLink
												subject={{ kind: "team", name: team.name }}
												render={
													<Link
														to="/w/$workspaceSlug/teams/$teamId"
														params={params}
														search={periodSearch(picker.period)}
													/>
												}
											/>
											{team.hidden && <span className="ml-2 text-muted-foreground">Hidden</span>}
											<Collapsible>
												<CollapsibleSummary>
													{formatNumber(team.members.length)}{" "}
													{team.members.length === 1 ? "member" : "members"}
												</CollapsibleSummary>
												<CollapsibleContent>
													<ul className="space-y-2 py-1">
														{team.members.map((person) => (
															<li key={person.id}>
																<PeopleLink
																	subject={{
																		kind: "person",
																		name: person.name,
																		avatarUrl: person.avatarUrl,
																	}}
																	render={
																		<Link
																			to="/w/$workspaceSlug/people/$personId"
																			params={{ workspaceSlug, personId: `scm-${person.id}` }}
																		/>
																	}
																/>
															</li>
														))}
													</ul>
												</CollapsibleContent>
											</Collapsible>
										</div>
										<div className="min-w-0">
											<span className="text-xs text-muted-foreground xl:sr-only">
												Members’ contributions by week
											</span>
											{activity.status === "loading" ? (
												<Skeleton className="h-14" />
											) : (
												people && (
													<div className="flex items-center gap-3">
														<span className="tabular-nums">{formatNumber(total)}</span>
														<div className="min-w-0 flex-1">
															<BucketBars
																bucket="WEEK"
																span={people}
																name="Contributions"
																rows={series}
																scaleMax={scaleMax}
																fill={ACTIVITY_TONES.accent.fill}
																showAxis={false}
																selected={start}
																linkFor={(value) => (
																	<Toggle
																		size={null}
																		variant={null}
																		pressed={value === start}
																		onPressedChange={(pressed) =>
																			setSelected(
																				pressed ? { team: team.id, start: value } : undefined,
																			)
																		}
																	/>
																)}
															/>
														</div>
													</div>
												)
											)}
										</div>
										<div>
											{open.status === "loading" ? (
												<Skeleton className="h-5 w-20" />
											) : (
												open.status === "ready" &&
												(waiting.length > 0 ? (
													<>
														<InlineLink
															render={
																<Link
																	to="/w/$workspaceSlug/teams/$teamId"
																	params={params}
																	hash="waiting"
																	search={periodSearch(picker.period)}
																/>
															}
														>
															{partial ? "At least " : ""}
															{formatNumber(waiting.length)} waiting
														</InlineLink>
														{oldest && (
															<p className="text-xs text-muted-foreground">
																Oldest opened {formatDate(oldest)}
															</p>
														)}
													</>
												) : (
													<span className="text-muted-foreground">
														{waitingLabel(partial, unavailable)}
													</span>
												))
											)}
										</div>
										<div className="min-w-0 space-y-1 wrap-anywhere">
											{activity.status === "loading" && <Skeleton className="h-8" />}
											{last ? (
												<>
													{last.work && (
														<p className="truncate" title={last.work.title}>
															{last.work.title}
														</p>
													)}
													<div className="flex flex-wrap items-center gap-x-3 text-xs text-muted-foreground">
														<Link
															to="/w/$workspaceSlug/people/$personId"
															className="hover:underline"
															params={{ workspaceSlug, personId: `scm-${latest.person.id}` }}
														>
															{latest.person.name}
														</Link>
														<time
															title={formatDateTime(last.occurredAt)}
															dateTime={last.occurredAt.toISOString()}
														>
															{timeAgo(last.occurredAt, now)}
														</time>
													</div>
												</>
											) : (
												people && (
													<span className="text-muted-foreground">No activity in this period</span>
												)
											)}
										</div>
										{coverage?.status === "ready" && open.status === "ready" && (
											<TeamReviews
												reviewLink={reviewLink}
												reviews={teamReviews(team.members, work, coverage.members)}
											/>
										)}
									</div>
									{start !== undefined && people && (
										<div
											id={`week-${team.id}`}
											className="mt-3 space-y-2 rounded-lg bg-muted px-4 py-3"
										>
											<h3 className="font-medium">
												{utcBucketLabel(new Date(start), "WEEK", people)}
											</h3>
											{series.find((row) => row.start === start)?.count === 0 && (
												<p>No contributions this week</p>
											)}
											{members.map(({ person, weeks }) => {
												const count = weeks.find(
													(week) => week.start.getTime() === start,
												)?.contributions;
												return count !== undefined && count > 0 ? (
													<p key={person.id} className="flex justify-between gap-3">
														<PeopleLink
															subject={{ kind: "person", name: person.name }}
															render={
																<Link
																	to="/w/$workspaceSlug/people/$personId"
																	params={{ workspaceSlug, personId: `scm-${person.id}` }}
																	search={{
																		...periodSearch(picker.period),
																		week: new Date(start).toISOString().slice(0, 10),
																	}}
																/>
															}
														/>
														<span className="tabular-nums">{formatNumber(count)}</span>
													</p>
												) : null;
											})}
										</div>
									)}
								</li>
							);
						})}
					</ul>
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/people"
								params={{ workspaceSlug }}
								search={{ all: true, team: "none" }}
							/>
						}
					>
						See people without a team
					</InlineLink>
				</>
			)}
		</div>
	);
}

function waitingLabel(partial: boolean, unavailable: boolean) {
	if (unavailable) {
		return "Work unavailable";
	}
	return partial ? "Partial list" : "None waiting";
}
