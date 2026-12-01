import type { AgentAction } from "@ui-sdk/react/agent";

/**
 * The actions that page tools may run (ADR 0170 decision 1). Each one changes a value on the page and
 * writes nothing. `press` is not here: a press can start an effect with no reverse, and a missing
 * `data-agent-confirm` would then let text on the page cause it.
 */
const PAGE_ACTIONS: ReadonlySet<string> = new Set([
	"setValue",
	"setChecked",
	"setPressed",
	"clear",
	"setOpen",
	"open",
	"close",
	"toggle",
]);

/**
 * Decides a step for Hephaestus and for a browser assistant alike. A step with `confirm` is one that
 * only the person takes, so no code answers it for them.
 */
export function allowPageStep(step: Pick<AgentAction, "action" | "confirm">): boolean {
	return step.confirm === undefined && PAGE_ACTIONS.has(step.action);
}
