import { z } from "zod";

import { id, pin } from "../../platform/runtime/schema.ts";
import { type Host, policy, sha } from "../../platform/runtime/transport.ts";

export const event = z.strictObject({
	cause: z.strictObject({ id, source: id, at: z.iso.datetime() }),
	to: z.strictObject({ kind: z.literal("run"), id }),
	event: z.strictObject({ kind: z.enum(["reply", "revision"]), pin }),
});
const payload = z.union([event.shape.event, z.strictObject({ kind: z.literal("timeout") })]);
const match = z.strictObject({ author: id, thread: id });
const winner = z.strictObject({
	id,
	at: z.iso.datetime(),
	selector: z.union([match, z.enum(["revision", "timeout"])]),
	payload,
});
export const reached = event.extend({
	event: z.strictObject({
		kind: z.literal("reached"),
		step: z.string().regex(/^[0-9a-f]{64}$/u),
		payload,
	}),
});
export const selector = match.extend({ withinMs: z.int().min(1) });
export type Signal = z.infer<typeof event> & { thread?: string; author?: string };
export type Reached = z.infer<typeof reached>["event"];
export async function wait(
	host: Host,
	path: string[],
	cause: string,
	at: string,
	request: z.infer<typeof selector>,
	record: (until: string) => Promise<void>,
) {
	const type = await sha(JSON.stringify([host.binding.workspace, host.binding.run, cause, path]));
	const until = await host.step.do(
		`due-${type}`,
		policy,
		async () => Date.parse(at) + request.withinMs,
	);
	const due = new Date(until).toISOString();
	const { thread, author } = request;
	const registration = await host.java(
		"watch",
		type,
		{ owner: host.owner, step: type, cause, until: due, selector: { thread, author } },
		z.strictObject({ registered: z.literal(true), winner: winner.optional() }),
	);
	if (registration.winner) {
		return registration.winner.payload;
	}
	await record(due);
	// Java owns the deadline. Engine timeouts renew the listener after an outage.
	for (let attempt = 0; ; attempt += 1) {
		try {
			const wake = await host.step.waitForEvent(`wait-${type}-${attempt}`, {
				type,
				timeout: "1 day",
			});
			await host.active();
			return payload.parse(wake.payload);
		} catch (error) {
			if (!(error instanceof Error && error.name === "WorkflowTimeoutError")) {
				throw error;
			}
			await host.active();
		}
	}
}
