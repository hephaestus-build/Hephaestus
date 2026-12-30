import type {
	ActivityPeople,
	ActivityPerson,
	ActivitySourcePeople,
	ProviderOrigin,
} from "@/api/types.gen";
import { isAvailableReference } from "@/lib/item-reference";
import type { PanelState } from "@/lib/panel-state";
import { nameOrder } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { coverageNote } from "./activity-coverage";
import { ambiguousKeys, repositoryNoun } from "./activity-options";
import { activityPersonName } from "./activity-people-rows";
import { activitySources } from "./activity-source";
import type { GroupState } from "./ActivityGroups";
import { toolOptions } from "./ActivityToolFilter";

export type ActivityPeopleState = PanelState<{
	people: ActivityPeople;
	stale: boolean;
	refreshFailure?: RefreshFailure;
}>;

export interface WorkspacePeopleRow {
	account: ActivityPerson;
	name: string;
	origin?: ProviderOrigin;
	sourceKey?: string;
	span: Pick<ActivityPeople, "from" | "to">;
	canOpen: boolean;
	first: boolean;
}
export type WorkspacePeopleState<Row = WorkspacePeopleRow> = PanelState<{
	providers?: string[];
	people: Row[];
	automation: Row[];
	coverage: { key: string; note: string }[];
	stale: boolean;
	refreshFailure?: RefreshFailure;
}>;

/** The grouped read replaces the single-source read, including while it loads or fails.
 * A login and a local user id cannot establish a shared identity across installations. */
export function workspacePeopleState(
	single: ActivityPeopleState,
	grouped?: GroupState<ActivitySourcePeople>,
): WorkspacePeopleState {
	const read = grouped ?? single;
	if (read.status !== "ready") {
		return read;
	}
	const people: WorkspacePeopleRow[] = [];
	const automation: WorkspacePeopleRow[] = [];
	const coverage: { key: string; note: string }[] = [];
	function append(data: ActivityPeople, source?: ProviderOrigin) {
		const accounts = [...data.people, ...data.automation];
		const ambiguous = ambiguousKeys(accounts.map((row) => row.person.login));
		const first = new Set(data.highlights.firstContributors);
		const span = { from: data.from, to: data.to };
		const note = coverageNote(data.coverage, repositoryNoun(data.repositories));
		if (note !== undefined) {
			coverage.push({
				key: source?.sourceKey ?? "single",
				note: source ? `${source.name} · ${note}` : note,
			});
		}
		for (const account of accounts) {
			const { person } = account;
			const { reference } = person;
			const available = isAvailableReference(reference);
			const origin = source ?? (available ? reference.origin : undefined);
			const canOpen =
				available &&
				reference.origin.sourceKey === origin?.sourceKey &&
				!ambiguous.has(person.login);
			const list = account.kind === "PERSON" ? people : automation;
			list.push({
				account,
				sourceKey: source?.sourceKey,
				span,
				origin,
				canOpen,
				name: activityPersonName(person),
				first: first.has(person.id),
			});
		}
	}
	if ("groups" in read) {
		const choices = toolOptions(activitySources(read.groups.map((group) => group.source)));
		for (const group of read.groups) {
			if (isAvailableReference(group.source)) {
				const { origin } = group.source;
				const choice = choices.find((option) => option.value === origin.sourceKey);
				append(group.people, { ...origin, name: choice?.label ?? origin.name });
			}
		}
	} else {
		append(read.people);
	}
	people.sort(
		(a, b) =>
			(b.account.lastWork?.occurredAt.getTime() ?? 0) -
				(a.account.lastWork?.occurredAt.getTime() ?? 0) || nameOrder.compare(a.name, b.name),
	);
	automation.sort((a, b) => nameOrder.compare(a.name, b.name));
	return {
		status: "ready",
		people,
		automation,
		coverage,
		stale: "stale" in read && read.stale,
		refreshFailure: "refreshFailure" in read ? read.refreshFailure : undefined,
	};
}
