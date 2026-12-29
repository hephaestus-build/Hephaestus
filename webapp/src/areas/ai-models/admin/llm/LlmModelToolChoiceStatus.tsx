import type { LlmApiProtocol } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import { TOOL_CHOICE_DEFS, toolChoiceApplies, toolChoiceStateOf } from "./tool-choice-defs";

export interface LlmModelToolChoiceStatusProps {
	apiProtocol: LlmApiProtocol;
	forcedToolChoice?: boolean;
}

/**
 * The tool choice of a model row in either console. A required tool is the normal case and draws
 * nothing, so only a model that reviews cannot require to call it stands out. The model's form
 * states all three.
 */
export function LlmModelToolChoiceStatus({
	apiProtocol,
	forcedToolChoice,
}: LlmModelToolChoiceStatusProps) {
	if (!toolChoiceApplies(apiProtocol)) {
		return null;
	}
	const state = toolChoiceStateOf(forcedToolChoice);
	// The label is the whole claim, so a narrow status column wraps it rather than cutting it.
	return state === "REQUIRED" ? null : (
		<StatusBadge wrap def={definitionFor(TOOL_CHOICE_DEFS, state)} />
	);
}
