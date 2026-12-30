import type { ReactNode } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { useActivityGrammar } from "./activity-grammar";

import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { STAT_TILE_GRID, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";

import { activityCategory } from "./activity-kind-defs";
import { activityPersonName, type ActivityPersonIdentity } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import type { ActivityStackEntry } from "./activity-search";
import { ActivityCategoryLevel } from "./ActivityCategoryLevel";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { PersonActivityLevel } from "./PersonActivityLevel";
import {
	publicActivitySpanLabel,
	publicCategoryChartState,
	type PublicPersonActivityState,
} from "./public-person-activity";
import { PublicPersonSummary } from "./PublicPersonSummary";

export interface PublicPersonDrawerProps {
	stack: ActivityStackEntry[];
	onClose: (depth: number) => void;
	period: ActivityPeriod;
	person: PublicPersonActivityState;
	/** The same login already published by the page, while its independent detail loads. */
	seed?: ActivityPersonIdentity;
	workLog: ActivityWorkLogState;
	categoryWorkLog: ActivityWorkLogState;
}

/** Published data has its own read boundary; the person and category levels share their renderers. */
export function PublicPersonDrawer({
	stack,
	onClose,
	period,
	person,
	seed,
	workLog,
	categoryWorkLog,
}: PublicPersonDrawerProps) {
	const grammar = useActivityGrammar();
	let identity: ActivityPersonIdentity | undefined;
	if (person.status === "ready") {
		identity = person.person.person;
	} else if (person.status === "loading" && person.seedAllowed !== false) {
		identity = seed;
	}
	const allowedWork = person.status === "ready" ? workLog : person;
	const allowedCategoryWork = person.status === "ready" ? categoryWorkLog : person;
	const pathAt = levelPathAt(stack, {
		pageLabel: "Public activity",
		labelOf: ({ target }) =>
			target.kind === "person"
				? activityPersonName(identity?.login === target.login ? identity : undefined)
				: activityCategory(target.category, grammar).label,
	});
	return (
		<DetailDrawerStack stack={stack} onClose={onClose}>
			{(_entry, level): ReactNode => {
				const target = stack[level.depth]?.target;
				if (target?.kind === "activity") {
					if (target.category === "comments") {
						return null;
					}
					return (
						<ActivityCategoryLevel
							nested={level.nested}
							path={pathAt(level)}
							category={target.category}
							period={period}
							person={identity}
							chart={publicCategoryChartState(person, target.category)}
							workLog={allowedCategoryWork}
							subject={{ people: "one" }}
						/>
					);
				}
				if (target?.kind !== "person") {
					return null;
				}
				const ready = person.status === "ready" ? person : undefined;
				return (
					<PersonActivityLevel
						nested={level.nested}
						path={pathAt(level)}
						user={identity}
						identityLoading={person.status === "loading" && identity === undefined}
						period={period}
						scope={ready && publicActivitySpanLabel(ready.person.from, ready.person.to)}
						summary={<PublicPersonSummaryRead state={person} />}
						repositories={
							ready && { status: "ready", rows: ready.person.repositories, stale: ready.stale }
						}
						workLog={allowedWork}
					/>
				);
			}}
		</DetailDrawerStack>
	);
}

function PersonSummarySkeleton() {
	return (
		<LoadingRegion label="Loading this person’s activity…">
			<div className="@container">
				<ul className={STAT_TILE_GRID} aria-hidden inert>
					{Array.from({ length: 4 }, (_, index) => (
						<li key={index} className="flex">
							<StatTileSkeleton>
								<Skeleton className="h-16 w-full" />
							</StatTileSkeleton>
						</li>
					))}
				</ul>
			</div>
		</LoadingRegion>
	);
}

function PublicPersonSummaryRead({ state }: { state: PublicPersonActivityState }) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load this person’s activity"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return <PersonSummarySkeleton />;
	}
	return (
		<PublicPersonSummary
			row={{
				counts: state.person.counts,
				weeks: state.person.weeks.map(({ start, counts }) => ({
					start,
					contributions: counts.contributions,
				})),
			}}
			stale={state.stale}
			span={{ from: state.person.from, to: state.person.to }}
		/>
	);
}
