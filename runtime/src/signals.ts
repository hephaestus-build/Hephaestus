import { z } from "zod";

import { id, pin } from "./schema.ts";
import { type Host, policy, sha } from "./transport.ts";

export const event = z.strictObject({
	cause: z.strictObject({ id, source: id, at: z.iso.datetime() }),
	to: z.strictObject({ kind: z.literal("run"), id }),
	event: z.strictObject({ kind: z.enum(["reply", "revision", "checks"]), pin }),
});
export const reached = event.extend({
	event: z.strictObject({ kind: z.literal("reached"), step: z.string().regex(/^[0-9a-f]{64}$/u) }),
});
export const selector = z.strictObject({
	author: id,
	thread: id,
	withinMs: z.int().min(1),
});
export type Subscription = z.infer<typeof selector> & {
	workspace: string;
	run: string;
	cause: string;
	step: string;
	until: number;
};
export type Signal = z.infer<typeof event> & { thread?: string; author?: string };
export function matches(s: Signal, w: Subscription) {
	if (Date.parse(s.cause.at) > w.until) {
		return false;
	}
	return (
		s.event.kind === "revision" ||
		(s.event.kind === "reply" && s.thread === w.thread && s.author === w.author)
	);
}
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
	const existing = await host.step.do(`watch-${type}`, policy, async () =>
		event.shape.event.nullable().parse(
			await host.registry.watch({
				...request,
				workspace: host.binding.workspace,
				run: host.binding.run,
				cause,
				step: type,
				until,
			}),
		),
	);
	if (existing) {
		return existing;
	}
	await record(new Date(until).toISOString());
	// Java owns the deadline. Engine timeouts renew the listener after an outage.
	for (let attempt = 0; ; attempt += 1) {
		try {
			const wake = await host.step.waitForEvent(`wait-${type}-${attempt}`, {
				type,
				timeout: "1 day",
			});
			await host.active();
			return z
				.union([event.shape.event, z.strictObject({ kind: z.literal("timeout") })])
				.parse(wake.payload);
		} catch (error) {
			if (!(error instanceof Error && error.name === "WorkflowTimeoutError")) {
				throw error;
			}
			await host.active();
		}
	}
}
