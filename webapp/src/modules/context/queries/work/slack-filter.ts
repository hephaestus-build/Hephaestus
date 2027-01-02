import { z } from "zod";

import { choices } from "@/modules/context/queries/work/work-address";

/** The filters that only Slack's threads have, by the names that the address and the read share. */
export const slackFilterSchema = z.object({
	/** The ids of channels. */
	channel: choices,
	/** Whether a thread has a reply. */
	answered: z.boolean().optional().catch(undefined),
});

export type SlackFilter = z.infer<typeof slackFilterSchema>;

export const NO_SLACK_FILTER = { channel: undefined, answered: undefined } satisfies SlackFilter;

/** The filter that the `query` of a number names, so that its link lists exactly what it counts. */
export function slackFilterOf(query: string): SlackFilter {
	const values = new URLSearchParams(query);
	const answered = values.get("answered");
	return slackFilterSchema.parse({
		channel: values.getAll("channel"),
		answered: answered === null ? undefined : answered === "true",
	});
}
