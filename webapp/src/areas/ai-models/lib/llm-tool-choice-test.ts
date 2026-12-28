import type { LlmModelCapabilities, ToolChoiceTestError } from "@/api/types.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export type ToolChoiceTestState =
	| { status: "idle" }
	| { status: "testing" }
	| { status: "failed"; message: string };

/**
 * Why a tool-choice test did not finish. The server names the class only, never the provider's
 * answer. A test that does not finish never changes the saved result.
 */
const TOOL_CHOICE_TEST_ERRORS: Record<ToolChoiceTestError, string> = {
	PROBE_UNAVAILABLE: "The test couldn’t be sent.",
	BUDGET: "The AI budget is used up, so the test wasn’t sent.",
	AUTH: "The provider didn’t accept the key.",
	TIMEOUT: "The provider didn’t answer in time.",
	PROVIDER_ERROR: "The provider answered with an error.",
	NO_CALL: "The model answered without the tool call, which doesn’t settle the test.",
};

/** A newer server can name a class that this build does not know. */
const TEST_ERROR_MESSAGES = new Map<string, string>(Object.entries(TOOL_CHOICE_TEST_ERRORS));

type Catalog = "instance" | "workspace";

function testErrorMessage(error: string | undefined, catalog: Catalog): string {
	if (error === "BUDGET" && catalog === "instance") {
		return "The installation budget blocked this test. Check Usage and budget.";
	}
	return (
		(error === undefined ? undefined : TEST_ERROR_MESSAGES.get(error)) ??
		"The test was inconclusive."
	);
}

/**
 * Warns after a save whose tool-choice test did not finish. The save itself succeeded, so it is no
 * error, and a test that finished or did not run says nothing.
 */
export function warnUntestedToolChoice(error: ToolChoiceTestError | undefined, catalog: Catalog) {
	if (error !== undefined) {
		toast.warning("Tool choice not tested", {
			description: `${testErrorMessage(error, catalog)} The model is saved but untested.`,
		});
	}
}

/** A probe for another model does not belong to the open form. */
export function toolChoiceTestState(
	modelId: number,
	probe: {
		status: "idle" | "pending" | "error" | "success";
		variables?: { path: { id: number } };
		data?: LlmModelCapabilities;
		error: unknown;
	},
	catalog: Catalog,
): ToolChoiceTestState {
	if (probe.variables?.path.id !== modelId) {
		return { status: "idle" };
	}
	switch (probe.status) {
		case "pending": {
			return { status: "testing" };
		}
		case "error": {
			return {
				status: "failed",
				message: problemDetailOf(
					probe.error,
					"The provider didn’t respond. The previous test result is still available.",
				),
			};
		}
		case "success": {
			if (probe.data?.forcedToolChoice === undefined) {
				return {
					status: "failed",
					message: `${testErrorMessage(probe.data?.error, catalog)} The previous test result is still available.`,
				};
			}
			return { status: "idle" };
		}
		case "idle": {
			return { status: "idle" };
		}
	}
}
