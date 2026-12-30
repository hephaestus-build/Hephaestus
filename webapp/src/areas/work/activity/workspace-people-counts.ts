import type { Person } from "@/api/types.gen";
import type { WorkCount, WorkCounts } from "@/areas/work/work-reads";
import { byProvider } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank, nameOrder } from "@/lib/text";
import type { CountedCategory } from "./ActivityCountCell";
import type { WorkspacePeopleState } from "./workspace-people";

export interface CountedPerson {
	key: string;
	latest?: Date;
	isYou: boolean;
	name: string;
	avatarUrl?: string;
	accounts: string[];
	counts: Map<string, Partial<Record<CountedCategory, WorkCount>>>;
}

export const countedCategories = ["pull-requests", "reviews", "issues"] as const;

/** The server groups by person and tool. A missing group in a capped answer says nothing about the count. */
export function workspacePeopleFromCounts(
	directory: readonly Person[],
	reads: Record<CountedCategory, WorkCounts>,
	viewerKey?: string,
) {
	const people: CountedPerson[] = [];
	const automation: CountedPerson[] = [];
	const rows = new Map<string, CountedPerson>();
	for (const { key, member, accounts } of directory) {
		const available = accounts.filter(({ reference }) => isAvailableReference(reference));
		const main = available[0]?.reference;
		if (!member && !main) {
			continue;
		}
		const name =
			firstNonBlank(member?.displayName, main?.title, main?.nativeLabel) ??
			(member ? "Unnamed member" : "Unnamed account");
		const row: CountedPerson = {
			key,
			isYou: key === viewerKey,
			name,
			avatarUrl: member?.avatarUrl ?? main?.avatarUrl,
			accounts: available.map(({ reference }) =>
				[reference.origin.name, reference.nativeLabel ?? reference.title].filter(Boolean).join(" "),
			),
			counts: new Map(),
		};
		rows.set(key, row);
		const list =
			available.length > 0 && available.every((account) => account.automated) ? automation : people;
		list.push(row);
	}
	const providers = new Set<string>();
	for (const category of countedCategories) {
		for (const { by, count, latest } of reads[category].groups) {
			const row = by.person === undefined ? undefined : rows.get(by.person);
			const tool = by.tool === undefined ? undefined : byProvider.get(by.tool.toUpperCase());
			if (!row || !tool) {
				continue;
			}
			if (latest && (!row.latest || row.latest < latest)) {
				row.latest = latest;
			}
			providers.add(tool.provider);
			const values = row.counts.get(tool.provider) ?? {};
			values[category] = count;
			row.counts.set(tool.provider, values);
		}
	}
	people.sort(
		(a, b) =>
			(b.latest?.getTime() ?? 0) - (a.latest?.getTime() ?? 0) || nameOrder.compare(a.name, b.name),
	);
	return {
		status: "ready",
		people: people.filter((row) => row.counts.size > 0),
		automation: automation.filter((row) => row.counts.size > 0),
		providers: [...providers].sort(),
		coverage: [],
		stale: false,
	} satisfies WorkspacePeopleState<CountedPerson>;
}
