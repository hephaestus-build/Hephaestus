import type { CatalogGroup, CatalogPractice } from "@/api/types.gen";
import { hasText } from "@/lib/text";
import { needsReview } from "./catalog-entry-state";
import type { CatalogSearch } from "./catalog-search";

function matches(haystack: (string | null | undefined)[], needle: string): boolean {
	return !needle || haystack.some((value) => value?.toLowerCase().includes(needle) === true);
}

export function filterCatalog(
	groups: readonly CatalogGroup[],
	practices: readonly CatalogPractice[],
	search: CatalogSearch,
) {
	const query = search.q ?? "";
	const status = search.status ?? "ALL";
	const kind = search.kind ?? "ALL";
	const reviewOnly = search.review === true;
	const needle = query.trim().toLowerCase();
	const groupBySlug = new Map(groups.map((group) => [group.slug, group]));
	const matchesStatus = (offered: boolean) =>
		status === "ALL" || (status === "OFFERED") === offered;

	const visiblePractices = practices.filter(
		(practice) =>
			(!reviewOnly || needsReview(practice)) &&
			matchesStatus(practice.offered) &&
			(kind === "ALL" || practice.kind === kind) &&
			matches(
				[
					practice.definition.name,
					practice.slug,
					practice.groupSlug,
					hasText(practice.groupSlug) ? groupBySlug.get(practice.groupSlug)?.name : undefined,
				],
				needle,
			),
	);
	const groupsHoldingMatches = new Set(
		visiblePractices
			.map((practice) => practice.groupSlug)
			.filter((slug): slug is string => hasText(slug)),
	);
	const visibleGroups = groups.filter(
		(group) =>
			groupsHoldingMatches.has(group.slug) ||
			(kind === "ALL" &&
				(!reviewOnly || needsReview(group)) &&
				matchesStatus(group.offered) &&
				matches([group.name, group.slug, group.description], needle)),
	);

	const canReorder = !needle && status === "ALL" && kind === "ALL" && !reviewOnly;

	return { visiblePractices, visibleGroups, canReorder };
}
