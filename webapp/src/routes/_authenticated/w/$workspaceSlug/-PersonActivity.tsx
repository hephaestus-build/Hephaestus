import { useState } from "react";
import type { WorkspaceListItem, UserInfo } from "@/api/types.gen";
import { categoryChartStateOf } from "@/areas/work/activity/activity-category-chart";
import { ActivityProvider, useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { activityCategory, ACTIVITY_CATEGORY_DEFS } from "@/areas/work/activity/activity-kind-defs";
import { activityPersonName } from "@/areas/work/activity/activity-people-rows";
import type { ActivityCategory } from "@/areas/work/activity/activity-search";
import { ActivityEmpty } from "@/areas/work/activity/ActivityEmpty";
import { ActivityTiles } from "@/areas/work/activity/ActivityTiles";
import { ActivityTrendChart } from "@/areas/work/activity/ActivityTrendChart";
import {
	memberRepositoryState,
	PersonActivitySections,
} from "@/areas/work/activity/PersonActivitySections";
import { workLogTitle } from "@/areas/work/activity/work-log-markdown";
import {
	useActivityPeople,
	useActivityPerson,
	useActivityWork,
} from "@/areas/work/hooks/use-activity";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { ItemReference } from "@/integrations/items/ItemReference";
import { isAvailableReference } from "@/lib/item-reference";
import { personActivityScope, personActivitySearch } from "./-person-activity-address";

type Scope = NonNullable<ReturnType<typeof personActivityScope>>;
interface ContentProps {
	scope: Scope;
	level: 2 | 3;
}

export function personActivityDetail(
	workspace: WorkspaceListItem,
	address: { pathname: string; search: Record<string, unknown> },
) {
	const prefix = `/w/${encodeURIComponent(workspace.workspaceSlug)}/people/`;
	if (
		workspace.status === "SUSPENDED" ||
		!address.pathname.startsWith(prefix) ||
		address.search.settings !== undefined ||
		stackInSearch(address.search.detail).length > 0
	) {
		return;
	}
	const search = personActivitySearch.safeParse(address.search);
	const scope = search.success
		? personActivityScope(workspace, address.pathname.slice(prefix.length), search.data)
		: undefined;
	if (!scope) {
		return;
	}
	return { title: "Person", content: <PersonActivityContent scope={scope} level={3} /> };
}

export function PersonActivityContent({ scope, level }: ContentProps) {
	const { workspaceSlug, period, team, repo, userId, origin } = scope;
	const result = useActivityPeople({ workspaceSlug, period, team, repo });
	if (result.status === "error") {
		return <QueryErrorAlert title="We could not load this person’s activity" {...result} />;
	}
	if (result.status === "loading" || result.stale) {
		return <ActivityTiles state={{ status: "loading" }} />;
	}
	if (result.refreshFailure) {
		return (
			<QueryErrorAlert
				title="We could not refresh this person’s activity"
				{...result.refreshFailure}
			/>
		);
	}
	const matches = [...result.people.people, ...result.people.automation].filter(
		({ person }) => person.id === userId,
	);
	const person = matches[0]?.person;
	if (
		matches.length !== 1 ||
		!person ||
		!isAvailableReference(person.reference) ||
		person.reference.origin.sourceKey !== origin.sourceKey
	) {
		return <ActivityEmpty absent="unavailable" />;
	}
	return (
		<ActivityProvider value={origin.provider}>
			<PersonReads key={JSON.stringify(scope)} person={person} scope={scope} level={level} />
		</ActivityProvider>
	);
}

function PersonReads({ person, scope, level }: ContentProps & { person: UserInfo }) {
	const [category, setCategory] = useState<ActivityCategory>();
	const grammar = useActivityGrammar();
	const name = activityPersonName(person);
	const label = category && activityCategory(category, grammar).label;
	const overview = useActivityPerson(scope);
	const workLog = useActivityWork({
		...scope,
		kinds: category && ACTIVITY_CATEGORY_DEFS[category].kinds,
		copy: { title: workLogTitle(label, name), people: false },
	});
	const identity = <ItemReference to={person.reference} level="named" />;
	return (
		<>
			{level === 2 ? <PageHeader title="Activity" description={identity} /> : identity}
			<PersonActivitySections
				level={level}
				period={scope.period}
				repositories={category ? undefined : memberRepositoryState(overview)}
				workLog={workLog}
				subject={{ people: "one", userId: person.id }}
				summary={
					category ? (
						<div className="space-y-4">
							<Button variant="ghost" onClick={() => setCategory(undefined)}>
								All activity
							</Button>
							<ActivityTrendChart state={categoryChartStateOf(overview, category)} />
						</div>
					) : (
						<ActivityTiles state={overview} onCategory={setCategory} />
					)
				}
			/>
		</>
	);
}
