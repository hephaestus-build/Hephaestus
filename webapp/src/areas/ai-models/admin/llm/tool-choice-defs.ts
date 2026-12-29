import { CircleDashedIcon, ShuffleIcon, WrenchIcon } from "lucide-react";

import type { LlmApiProtocol } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/** What reviews do with the model's tool call, from the saved result of its tool-choice test. */
export type ToolChoiceState = "REQUIRED" | "MODEL_DECIDES" | "NOT_TESTED";

export const TOOL_CHOICE_DEFS: StatusDefs<ToolChoiceState> = {
	REQUIRED: {
		label: "Reviews require the tool",
		icon: WrenchIcon,
		badgeVariant: "success",
		description: "A test showed that the model makes a required tool call, so reviews require it.",
	},
	MODEL_DECIDES: {
		label: "The model decides",
		icon: ShuffleIcon,
		badgeVariant: "secondary",
		description:
			"The model rejects a required tool, so reviews let it decide when to call the tool. Reviews are less reliable.",
	},
	NOT_TESTED: {
		label: "Not tested",
		icon: CircleDashedIcon,
		badgeVariant: "warning",
		description:
			"Until a test finishes, the model decides when to call the tool. Test the model to check whether reviews can require a tool call.",
	},
};

/** The server sends no value until a test finishes. */
export function toolChoiceStateOf(forcedToolChoice: boolean | undefined): ToolChoiceState {
	if (forcedToolChoice === true) {
		return "REQUIRED";
	}
	return forcedToolChoice === false ? "MODEL_DECIDES" : "NOT_TESTED";
}

/** Reviews on the Messages API always let the model decide, so the test does not apply there. */
export function toolChoiceApplies(apiProtocol: LlmApiProtocol): boolean {
	return apiProtocol !== "anthropic-messages";
}
