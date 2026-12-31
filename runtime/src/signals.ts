import { z } from "zod";
import { id, pin } from "./schema.ts";
import { type Host, policy, sha } from "./transport.ts";

export const event = z.strictObject({
	cause: z.strictObject({ id, source: id, at: z.iso.datetime() }),
	to: z.strictObject({ kind: z.literal("run"), id }),
	event: z.strictObject({ kind: z.enum(["reply", "revision", "checks"]), pin }),
});
export const selector = z.strictObject({
	author: id,
	thread: id,
	withinMs: z
		.int()
		.min(1)
		.max(30 * 24 * 60 * 60 * 1000),
});
export type Subscription = z.infer<typeof selector> & { until: number };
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
	request: z.infer<typeof selector>,
	record: (until: string) => Promise<void>,
) {
	const type = await sha(JSON.stringify(path));
	const until = await host.step.do(
		`due-${type}`,
		policy,
		async () => Date.now() + request.withinMs,
	);
	const existing = await host.step.do(`watch-${type}`, policy, async () =>
		event.shape.event.nullable().parse(await host.registry.watch(type, { ...request, until })),
	);
	if (existing) {
		return existing;
	}
	await record(new Date(until).toISOString());
	try {
		const wake = await host.step.waitForEvent(`wait-${type}`, {
			type,
			timeout: Math.max(1, until - Date.now()),
		});
		await host.active();
		return event.shape.event.parse(wake.payload);
	} catch (error) {
		if (error instanceof Error && error.name === "WorkflowTimeoutError") {
			await host.registry.unwatch(type);
			return { kind: "timeout" };
		}
		throw error;
	}
}
