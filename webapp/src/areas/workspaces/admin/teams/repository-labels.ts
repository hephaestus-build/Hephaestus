import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";
import { refText } from "@/integrations/items/sentence";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";

// A sync can replace a label's row without changing its case-insensitive name.
export function labelKey(label: LabelInfo) {
	const { reference } = label;
	if (!isVisibleReference(reference)) {
		return label.id;
	}
	const name = (reference.nativeLabel ?? reference.title)?.toLowerCase();
	return JSON.stringify([reference.origin.sourceKey, reference.kind, name ?? label.id]);
}

export function labelForRepository(label: LabelInfo, repository: RepositoryInfo) {
	const { reference } = repository;
	return (
		isAvailableReference(reference) &&
		isVisibleReference(label.reference) &&
		label.reference.origin.sourceKey === reference.origin.sourceKey &&
		(label.repository === undefined || label.repository.id === repository.id)
	);
}

export function selectedLabels(team: TeamInfo, repository: RepositoryInfo) {
	const selected = new Map<string | number, LabelInfo>();
	for (const label of team.labels) {
		if (label.repository?.id !== repository.id || !labelForRepository(label, repository)) {
			continue;
		}
		const key = labelKey(label);
		if (!selected.has(key)) {
			selected.set(key, label);
		}
	}
	return selected;
}

export function byLabel(a: LabelInfo, b: LabelInfo) {
	return refText(a.reference, "named").localeCompare(refText(b.reference, "named"));
}
