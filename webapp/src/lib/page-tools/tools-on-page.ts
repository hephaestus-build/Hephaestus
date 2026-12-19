import type { AgentComponent, createAgent } from "@ui-sdk/react/agent";
import { z } from "zod";

type Agent = ReturnType<typeof createAgent>;

const actInput = z.strictObject({
	steps: z.array(
		z.strictObject({
			ref: z.string(),
			action: z.string(),
			args: z.array(z.unknown()).optional(),
		}),
	),
});

const queryInput = z.object({
	text: z.string().optional(),
	within: z.string().optional(),
	kind: z.string().optional(),
	closed: z.boolean().optional(),
	from: z.number().int().optional(),
});

/**
 * Whether the entry is the last state of a component that left the page. UI SDK remembers those until
 * the document reloads, also across a switch of the workspace, and lists them with no action and no
 * `disabled`. `query({ closed: true })` marks what it read behind a closed tab or section `offPage` too,
 * but with its actions, or as disabled: that is part of this page. A part with neither, such as a
 * progress bar behind a closed tab, looks like one that left, so it is left out too.
 */
function hasLeft(entry: AgentComponent): boolean {
	return entry.offPage === true && entry.actions.length === 0 && entry.disabled !== true;
}

/**
 * UI SDK's three page tools without what left the page: a page tool reads only what is on the page now
 * (ADR 0170 decision 1). Every caller that hands a result to an assistant goes through here.
 */
export function toolsOnPage(agent: Agent) {
	const snapshot = () => agent.snapshot().filter((entry) => !hasLeft(entry));
	return {
		snapshot,
		query: async (input: unknown) => {
			const found = await agent.query(queryInput.parse(input ?? {}));
			return "error" in found ? found : found.filter((entry) => !hasLeft(entry));
		},
		act: async (input: unknown, options?: { signal?: AbortSignal }) => {
			const result = await agent.act(actInput.parse(input), options);
			const onPage = new Set(
				snapshot()
					.filter((entry) => entry.offPage !== true)
					.map((entry) => entry.ref),
			);
			// A key is the ref, a space and the label. A long page's snapshot stops at 100 components, and a
			// value of one past that is left out too: `query` still finds it.
			const values = Object.fromEntries(
				Object.entries(result.values).filter(([key]) => onPage.has(key.split(" ", 1)[0] ?? "")),
			);
			return { ...result, values };
		},
	};
}
