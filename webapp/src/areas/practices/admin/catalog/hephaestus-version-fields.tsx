import type { ReactNode } from "react";
import { describeCatalogWorkflow } from "@/areas/practices/vocabulary/catalog-workflow";

import type {
	GroupDefinition,
	PracticeDefinition,
	PracticeDefinitionOptions,
	WorkflowPackage,
} from "@/api/types.gen";
import {
	PracticeGuideVersion,
	PracticeVisualVersion,
} from "@/areas/practices/admin/practice-editor/practice-guidance-version";
import {
	definitionFieldText,
	readLines,
	scanComparisonLines,
} from "@/areas/practices/admin/practices/practice-definition-fields";
import { aboutLabel } from "@/areas/practices/vocabulary/about-role-labels";
import { humanizeToken } from "@/lib/humanize";

export interface VersionField {
	label: string;
	value: ReactNode;
	mono?: boolean;
}

function textOrNotSet(value: string | null): string {
	return value === null || value === "" ? "Not set" : value;
}

export function groupVersionFields(shipped: GroupDefinition): VersionField[] {
	return [
		{ label: "Name", value: shipped.name },
		{ label: "Description", value: textOrNotSet(shipped.description) },
		{ label: "Icon", value: shipped.icon === null ? "Not set" : humanizeToken(shipped.icon) },
		{ label: "Color", value: shipped.color === null ? "Not set" : humanizeToken(shipped.color) },
	];
}

export function practiceVersionFields(
	shipped: PracticeDefinition,
	itemKind: string,
	definitionOptions: PracticeDefinitionOptions,
	workflowPackage?: WorkflowPackage | null,
): VersionField[] {
	const itemType = definitionOptions.itemTypes.find((option) => option.kind === itemKind);
	const eventLabel = (name: string) =>
		itemType?.events.find((event) => event.name === name)?.label ?? "Other event";
	const sourceLabel = (source: string) =>
		itemType?.readSources.find((option) => option.source === source)?.label ?? source;
	const stateLines = Object.entries(shipped.reviewOn.state).map(([name, values]) => {
		const dimension = itemType?.reviewOnStateDimensions.find((option) => option.name === name);
		const valueLabels = values.map(
			(value) => dimension?.values.find((option) => option.value === value)?.label ?? value,
		);
		return `${dimension?.label ?? humanizeToken(name)}: ${valueLabels.join(", ")}`;
	});
	const { scan, guidance } = shipped;
	return [
		{ label: "Name", value: shipped.name },
		{
			label: "Review on",
			value:
				shipped.reviewOn.events.length === 0 && stateLines.length === 0
					? "Only when someone asks for a review"
					: [...shipped.reviewOn.events.map(eventLabel), ...stateLines].join("\n"),
		},
		{
			label: "Applies when",
			value: definitionFieldText(shipped, "APPLIES_WHEN"),
		},
		{ label: "About", value: aboutLabel(shipped.about) },
		{ label: "Reads", value: readLines(shipped.reads, sourceLabel).join("\n") },
		{ label: "Reviewed by", value: definitionFieldText(shipped, "REVIEWED_BY") },
		{ label: "Criteria", value: shipped.criteria },
		{ label: "Questions", value: definitionFieldText(shipped, "QUESTIONS") },
		shipped.script !== null && !workflowPackage
			? { label: "Script", value: shipped.script, mono: true }
			: {
					label: "Workflow",
					value: describeCatalogWorkflow(workflowPackage, shipped.reviewedBy.by),
				},
		{
			label: "Repository reviews",
			value: scanComparisonLines(scan, itemKind, sourceLabel).join("\n"),
		},
		{
			label: "Line notes",
			value: shipped.lineNotes
				? "Feedback can appear on a changed line."
				: "Feedback stays in the summary, not on a changed line.",
		},
		{ label: "Why it matters", value: textOrNotSet(guidance.whyItMatters) },
		{ label: "What good looks like", value: textOrNotSet(guidance.whatGoodLooksLike) },
		{ label: "Going well", value: textOrNotSet(guidance.goingWell) },
		{
			label: "Visual",
			value:
				guidance.visual === null ? "Not set" : <PracticeVisualVersion visual={guidance.visual} />,
		},
		{
			label: "Guide",
			value: guidance.guide === null ? "Not set" : <PracticeGuideVersion guide={guidance.guide} />,
		},
	];
}
