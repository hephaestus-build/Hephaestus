import { CircleAlertIcon } from "lucide-react";

import type { ToolChoiceTestState } from "@/areas/ai/models/forms/llm-tool-choice-test";
import { definitionFor } from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertRegion } from "@/components/ui/alert";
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
			<AlertRegion>
				<p className="text-sm">{label}</p>
			</AlertRegion>
			<AlertRegion priority="assertive">
				{test.status === "failed" && (
					<Alert variant="destructive">
						<CircleAlertIcon aria-hidden />
						<AlertDescription>{test.message}</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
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
