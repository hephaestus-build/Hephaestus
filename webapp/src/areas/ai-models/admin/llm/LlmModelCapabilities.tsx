import type { ToolChoiceTestState } from "@/areas/ai-models/lib/llm-tool-choice-test";
import { definitionFor } from "@/components/common/status-def";
import { Button } from "@/components/ui/button";
import { FieldDescription, FieldLegend, FieldSet } from "@/components/ui/field";

import { TOOL_CHOICE_DEFS, toolChoiceStateOf } from "./tool-choice-defs";

export interface LlmModelCapabilitiesProps {
	supported?: boolean;
	test: ToolChoiceTestState;
	onProbe: () => void;
}

/** The same saved capability and immediate test serve both catalogs. */
export function LlmModelCapabilities({ supported, test, onProbe }: LlmModelCapabilitiesProps) {
	const isPending = test.status === "testing";
	const state = definitionFor(TOOL_CHOICE_DEFS, toolChoiceStateOf(supported));
	const label = isPending ? "Testing tool choice…" : `${state.label}. ${state.description}`;
	return (
		<FieldSet>
			<FieldLegend variant="label">Tool choice</FieldLegend>
			<p className="text-sm" role="status">
				{label}
			</p>
			{test.status === "failed" && (
				<div role="alert" className="text-sm font-normal text-destructive">
					{test.message}
				</div>
			)}
			<FieldDescription>
				Tests whether reviews can require a tool call. Hephaestus also tests a model when you add
				it, turn it on or change its key. Each test sends two short requests that your provider can
				charge for.
			</FieldDescription>
			<div>
				<Button pending={isPending} type="button" variant="outline" size="sm" onClick={onProbe}>
					{isPending ? "Testing…" : "Test tool choice"}
				</Button>
			</div>
		</FieldSet>
	);
}
