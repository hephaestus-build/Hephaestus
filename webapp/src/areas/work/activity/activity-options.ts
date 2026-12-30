import type { ActivityRepository } from "@/api/types.gen";
import { describeText, referenceScope } from "@/integrations/items/ladder";
import { workNames } from "@/lib/item-kinds";
import { isVisibleReference } from "@/lib/item-reference";

// The route accepts one login, team slug or repository key. It cannot select one of several matches.
export function ambiguousKeys(keys: readonly string[]) {
	const seen = new Set<string>();
	const repeated = new Set<string>();
	for (const key of keys) {
		if (seen.has(key)) {
			repeated.add(key);
		}
		seen.add(key);
	}
	return repeated;
}

type Repository = Pick<ActivityRepository, "key" | "reference">;

export function repositoryNoun(repositories: readonly Repository[]) {
	const kinds = repositories.flatMap(({ reference }) =>
		isVisibleReference(reference) ? [{ key: reference.kind, name: reference.noun }] : [],
	);
	const name = workNames(kinds);
	return kinds.length === repositories.length && name.one !== "work"
		? name
		: { one: "repository", many: "repositories" };
}

export function repositoryOptions(
	repositories: readonly Repository[],
	selected: readonly string[],
) {
	const repeated = ambiguousKeys(repositories.map(({ key }) => key));
	const scope = referenceScope(repositories.map(({ reference }) => reference));
	const labels = new Map<string, string>();
	for (const { key, reference } of repositories) {
		if (!repeated.has(key) && isVisibleReference(reference)) {
			labels.set(key, describeText(reference, "placed", undefined, scope));
		}
	}
	// A URL filter must remain removable even when the source has gone away.
	for (const key of selected) {
		if (!labels.has(key)) {
			labels.set(key, repeated.has(key) ? "Multiple matches" : "Unavailable filter");
		}
	}
	return Array.from(labels, ([value, label]) => ({ value, label }));
}
