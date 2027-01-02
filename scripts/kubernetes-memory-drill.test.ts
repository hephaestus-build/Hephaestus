import assert from "node:assert/strict";
import { test } from "node:test";

import { evictionOrder, unsampled, workingSets } from "./kubernetes-memory-drill.ts";

const event = (name: string, time: string, reason = "Evicted") => ({
	reason,
	involvedObject: { name },
	firstTimestamp: time,
});

await test("eviction evidence uses event time, excludes other Pods and does not confuse OOM with eviction", () => {
	assert.deepEqual(
		evictionOrder({
			items: [
				event("roles", "2026-11-05T10:00:30Z"),
				event("unrelated", "2026-11-05T10:00:00Z"),
				event("backups", "2026-11-05T10:00:10Z"),
				event("roles", "2026-11-05T10:00:00Z", "OOMKilling"),
			],
		}),
		["backups", "roles"],
	);
	assert.throws(
		() =>
			evictionOrder({
				items: [event("backups", "2026-11-05T10:00:30Z"), event("roles", "2026-11-05T10:00:30Z")],
			}),
		/establish an order/u,
	);
	assert.throws(() => evictionOrder({ items: [event("backups", "invalid")] }), /ISO timestamp/u);
});

const mib = (value: number) => value * 1024 * 1024;
const pod = (name: string, workingSetBytes?: number) => ({
	podRef: { name },
	memory: workingSetBytes === undefined ? {} : { workingSetBytes },
});

await test("the drill waits until each fixture's sample shows touched memory below its request, and names what it read", () => {
	const settled = workingSets({
		pods: [
			pod("backups", mib(43)),

			pod("roles", mib(107)),
			pod("other"),
		],
	});
	assert.deepEqual(unsampled(settled), []);
	// A container that the kubelet has not sampled yet has no working set, or one from before its allocation.
	assert.deepEqual(unsampled(workingSets({ pods: [pod("backups"), pod("roles", mib(20))] })), [
		"backups: no sample; it needs more than 32 MiB and less than 192 MiB",
		"roles: 20.0 MiB; it needs more than 96 MiB and less than 192 MiB",
	]);
	assert.deepEqual(
		unsampled(
			workingSets({
				pods: [pod("backups", mib(43)), pod("roles", mib(192))],
			}),
		),
		["roles: 192.0 MiB; it needs more than 96 MiB and less than 192 MiB"],
	);
});
