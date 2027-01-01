import type {
	AppliesWhen,
	PracticeDefinition,
	PracticeItemTypeOption,
	PracticeReadSource,
	PracticeReads,
	ReviewedBy,
} from "@/api/types.gen";
import { aboutLabel } from "@/areas/practices/vocabulary/about-role-labels";
import {
	REVIEWED_BY_DESCRIPTIONS,
	REVIEWED_BY_LABELS,
} from "@/components/practice-vocabulary/reviewed-by-defs";
import { equalDraftValues } from "@/lib/equal-draft-values";
import {
	PRACTICE_DEFINITION_FIELDS,
	type PracticeDefinitionField,
} from "@/lib/practice-definition";
import { hasText } from "@/lib/text";

export const FIELD_ORDER = [
	"NAME",
	"REVIEW_ON",
	"APPLIES_WHEN",
	"ABOUT",
	"READS",
	"REVIEWED_BY",
	"CRITERIA",
	"SCRIPT",
	"COMMENT_AT_PLACE",
	"GUIDANCE",
] as const satisfies readonly PracticeDefinitionField[];

export function definitionDifferences(
	current: PracticeDefinition,
	offered: PracticeDefinition,
): PracticeDefinitionField[] {
	return FIELD_ORDER.filter((field) => {
		const { key } = PRACTICE_DEFINITION_FIELDS[field];
		return !equalDraftValues(current[key], offered[key]);
	});
}

export const READ_NEED_LABELS: Record<PracticeReadSource["need"], string> = {
	REQUIRED: "required",
	COMPLETE: "required in full",
	OPTIONAL: "optional",
};

export function reviewedByLines(reviewedBy: ReviewedBy): string[] {
	const reason = reviewedBy.humanReason;
	return [
		REVIEWED_BY_LABELS[reviewedBy.by],
		...(reviewedBy.by === "NOBODY" ? [REVIEWED_BY_DESCRIPTIONS.NOBODY] : []),
		...(reason === null ? [] : [reason.description]),
		// A practice keeps its limits under every reviewer, but they describe what Hephaestus cannot judge.
		...(reviewedBy.by === "HEPHAESTUS" ? reviewedBy.limits.map((limit) => limit.description) : []),
	];
}

export function appliesWhenLines(
	appliesWhen: AppliesWhen | null,
	itemType?: PracticeItemTypeOption,
): string[] {
	if (appliesWhen === null) {
		return ["Always"];
	}
	const sourceLabel = (source: string) =>
		itemType?.applicabilitySources.find((option) => option.source === source)?.label ?? source;
	return [
		...appliesWhen.anyOf.flatMap((clause) => [
			...(clause.changedPath ? [`Changes a path matching ${clause.changedPath.join(", ")}`] : []),
			...(clause.diffContains ? [`The change contains ${clause.diffContains.join(", ")}`] : []),
			...(clause.merged === undefined
				? []
				: [clause.merged ? "The work has merged" : "The work has not merged"]),
			...(hasText(clause.hasItems) ? [`Has items in “${sourceLabel(clause.hasItems)}”`] : []),
		]),
		`Otherwise: ${appliesWhen.otherwise}`,
	];
}

export function readSourceLabel(source: string, itemType?: PracticeItemTypeOption) {
	return itemType?.readSources.find((option) => option.source === source)?.label ?? source;
}

export function reviewOnLines(
	reviewOn: PracticeDefinition["reviewOn"],
	itemType?: PracticeItemTypeOption,
) {
	const eventLabel = (name: string) =>
		itemType?.events.find((event) => event.name === name)?.label ?? name;
	const stateLines = Object.entries(reviewOn.state).map(([name, values]) => {
		const dimension = itemType?.reviewOnStateDimensions.find(
			(candidate) => candidate.name === name,
		);
		const valueLabel = (value: string) =>
			dimension?.values.find((candidate) => candidate.value === value)?.label ?? value;
		return `${dimension?.label ?? name}: ${values.map(valueLabel).join(", ")}`;
	});

	return reviewOn.events.length === 0 && stateLines.length === 0
		? ["Only when someone asks"]
		: [...reviewOn.events.map(eventLabel), ...stateLines];
}

export function fileExtensionsLine(extensions: readonly string[]) {
	return `Only files ending in ${extensions.join(", ")}`;
}

export function readLines(
	reads: PracticeReads,
	sourceLabel: (source: string) => string = (source) => source,
): string[] {
	return [
		...reads.sources.map(
			({ source, need }) => `${sourceLabel(source)} (${READ_NEED_LABELS[need]})`,
		),
		...(reads.extensions ? [fileExtensionsLine(reads.extensions)] : []),
	];
}

export function definitionFieldText(
	definition: PracticeDefinition,
	field: PracticeDefinitionField,
	itemType?: PracticeItemTypeOption,
): string {
	const sourceLabel = (source: string) => readSourceLabel(source, itemType);
	switch (field) {
		case "NAME": {
			return definition.name;
		}
		case "CRITERIA": {
			return definition.criteria;
		}
		case "SCRIPT": {
			return definition.script ?? "Built-in";
		}
		case "ABOUT": {
			return aboutLabel(definition.about);
		}
		case "COMMENT_AT_PLACE": {
			return definition.commentAtPlace ? "At the relevant place" : "On the whole item";
		}
		case "REVIEWED_BY": {
			return reviewedByLines(definition.reviewedBy).join("\n");
		}
		case "APPLIES_WHEN": {
			return appliesWhenLines(definition.appliesWhen, itemType).join("\n");
		}
		case "READS": {
			return readLines(definition.reads, sourceLabel).join("\n");
		}
		case "REVIEW_ON": {
			return reviewOnLines(definition.reviewOn, itemType).join("\n");
		}
		case "GUIDANCE": {
			const { whyItMatters, whatGoodLooksLike, goingWell } = definition.guidance;
			return [
				`Why it matters: ${whyItMatters ?? "Not set"}`,
				`What good looks like: ${whatGoodLooksLike ?? "Not set"}`,
				`Going well: ${goingWell ?? "Not set"}`,
			].join("\n");
		}
	}
}
