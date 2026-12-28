import type {
	AppliesWhen,
	PracticeDefinition,
	PracticeItemTypeOption,
	PracticeReadSource,
	PracticeReads,
	ReviewedBy,
	ScanDefinition,
} from "@/api/types.gen";
import { aboutLabel } from "@/areas/practices/vocabulary/about-role-labels";
import {
	REVIEWED_BY_DESCRIPTIONS,
	REVIEWED_BY_LABELS,
} from "@/components/practice-vocabulary/reviewed-by-defs";
import { equalDraftValues } from "@/lib/equal-draft-values";
import { ITEM_KIND, isKnownItemKind, itemKindLabel } from "@/lib/item-kinds";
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
	"QUESTIONS",
	"SCRIPT",
	"SCAN",
	"LINE_NOTES",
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

export function readLines(
	reads: PracticeReads,
	sourceLabel: (source: string) => string = (source) => source,
): string[] {
	return [
		`Read contract: ${reads.contract}`,
		...reads.sources.map(
			({ source, need }) => `${sourceLabel(source)} (${READ_NEED_LABELS[need]})`,
		),
	];
}

/** What a practice does in a repository review. One about the repository itself chooses no files. */
export function scanLines(scan: ScanDefinition | null, itemKind?: string): string[] {
	if (itemKind === ITEM_KIND.repository) {
		return ["Judges the repository itself"];
	}
	if (scan === null) {
		return ["Not used in repository reviews"];
	}
	return [
		`Include: ${scan.include.join(", ")}`,
		...(scan.exclude.length > 0 ? [`Exclude: ${scan.exclude.join(", ")}`] : []),
		...(scan.context.length > 0 ? [`Context: ${scan.context.join(", ")}`] : []),
	];
}

export function scanComparisonLines(
	scan: ScanDefinition | null,
	itemKind?: string,
	sourceLabel?: (source: string) => string,
): string[] {
	if (scan === null) {
		return scanLines(scan, itemKind);
	}
	const kind = isKnownItemKind(scan.itemKind) ? itemKindLabel(scan.itemKind) : scan.itemKind;
	return [`Item kind: ${kind}`, ...readLines(scan.reads, sourceLabel), ...scanLines(scan)];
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
		case "QUESTIONS": {
			const questions = definition.questions ?? [];
			return questions.length === 0
				? "No questions"
				: questions
						.map((question, index) => `${index + 1}. ${question.text} (key: ${question.key})`)
						.join("\n");
		}
		case "SCRIPT": {
			return definition.script ?? "Built-in";
		}
		case "ABOUT": {
			return aboutLabel(definition.about);
		}
		case "LINE_NOTES": {
			return definition.lineNotes ? "Leaves line notes" : "Summary only";
		}
		case "REVIEWED_BY": {
			return reviewedByLines(definition.reviewedBy).join("\n");
		}
		case "APPLIES_WHEN": {
			return appliesWhenLines(definition.appliesWhen, itemType).join("\n");
		}
		case "SCAN": {
			return scanComparisonLines(definition.scan, itemType?.kind, sourceLabel).join("\n");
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
