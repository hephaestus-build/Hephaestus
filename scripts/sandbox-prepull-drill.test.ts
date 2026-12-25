import assert from "node:assert/strict";
import { test } from "node:test";

import { foundPresent, imageEvents, notReady, waitFor } from "./sandbox-prepull-drill.ts";

const event = (name: string, reason: string, message: string) => ({
	involvedObject: { name },
	reason,
	message,
});
const claim = (status?: unknown) => ({ metadata: { name: "drill" }, status });
const image = '"ghcr.io/hephaestus-build/agent@sha256:aaaa"';

await test("a sandbox counts as pre-pulled only when the kubelet found its image on the node", () => {
	const events = {
		items: [
			event("holder", "Pulling", `Pulling image ${image}`),
			event(
				"holder",
				"Pulled",
				`Successfully pulled image ${image} in 6.6s (6.6s including waiting)`,
			),
			event("sandbox", "Scheduled", "Successfully assigned the Pod"),
			event(
				"sandbox",
				"Pulled",
				`Container image ${image} already present on machine and can be accessed by the pod`,
			),
			event("sandbox", "Started", "Started container agent"),
		],
	};
	assert.deepEqual(
		imageEvents(events, "sandbox").map((entry) => entry.reason),
		["Pulled"],
	);
	assert.equal(foundPresent(imageEvents(events, "sandbox")), true);
	// The DaemonSet's Pod pulled the image, so a sandbox with those events would have waited for it.
	assert.equal(foundPresent(imageEvents(events, "holder")), false);
	// A Pod without image events proves nothing.
	assert.equal(foundPresent(imageEvents(events, "other")), false);
});

await test("a claim that its controller has not written a status to is not ready yet", () => {
	assert.equal(notReady(claim(), "claim"), "the claim has no status");
	assert.equal(notReady(claim({}), "claim"), "the claim has no Ready condition");
	assert.equal(
		notReady(claim({ conditions: [{ type: "Finished", status: "True" }] }), "claim"),
		"the claim has no Ready condition",
	);
	assert.equal(
		notReady(claim({ conditions: [{ type: "Ready", status: "True" }] }), "claim"),
		undefined,
	);
	// A status of another shape stops the drill: it can never become ready.
	assert.throws(() => notReady(claim("Ready"), "claim"), /claim\.status must be a JSON object/u);
});

await test("a wait that runs out of time says what was still missing", async () => {
	const refused = { type: "Ready", status: "False", reason: "TemplateNotFound" };
	await assert.rejects(
		waitFor("the sandbox", async () => notReady(claim({ conditions: [refused] }), "claim"), -1),
		/the sandbox did not happen within .* s: the claim has \{.*"reason":"TemplateNotFound"\}/u,
	);
});

await test("a wait goes on until nothing is missing", async () => {
	const answers = ["no event names the image", undefined];
	await waitFor("the image event", async () => answers.shift(), 5000);
	assert.equal(answers.length, 0);
});
