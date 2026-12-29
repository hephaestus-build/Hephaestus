import type { PracticeDefinition, PracticeItemTypeOption } from "@/api/types.gen";
import {
	PracticeGuideVersion,
	PracticeVisualVersion,
} from "@/areas/practices/admin/practice-editor/practice-guidance-version";
import { definitionFieldText } from "@/areas/practices/admin/practices/practice-definition-fields";
import { CodeBlock, CodeBlockActions, CodeBlockContent } from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import type { PracticeDefinitionField } from "@/lib/practice-definition";

export interface PracticeDefinitionFieldValueProps {
	definition: PracticeDefinition;
	field: PracticeDefinitionField;
	itemType?: PracticeItemTypeOption;
}

/** Render a definition as reviewers read it. Only a practice script needs line numbers and a copy action. */
export function PracticeDefinitionFieldValue({
	itemType,
	definition,
	field,
}: PracticeDefinitionFieldValueProps) {
	const { visual, guide } = definition.guidance;
	// Only a practice script is code. Every other field is prose, so it keeps the reading face.
	const script = field === "SCRIPT" ? definition.script : null;
	return (
		<div className="flex flex-col gap-2">
			{script === null ? (
				<p className="text-sm leading-relaxed wrap-anywhere whitespace-pre-wrap">
					{definitionFieldText(definition, field, itemType)}
				</p>
			) : (
				<CodeBlock size="sm">
					<CodeBlockActions>
						<CopyButton value={script} aria-label="Copy practice script" />
					</CodeBlockActions>
					<CodeBlockContent lineNumbers className="max-h-48">
						{script}
					</CodeBlockContent>
				</CodeBlock>
			)}
			{field === "GUIDANCE" && visual !== null && <PracticeVisualVersion visual={visual} />}
			{field === "GUIDANCE" && guide !== null && <PracticeGuideVersion guide={guide} />}
		</div>
	);
}
