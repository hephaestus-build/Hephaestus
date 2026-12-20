import assert from "node:assert/strict";
import { test } from "node:test";

import { originOf, targetManifests } from "./targets.ts";

const plugin = {
	name: "Hephaestus",
	id: "plugin",
	networkAccess: { allowedDomains: ["https://hephaestus.build"], reasoning: "Why" },
};
const widget = { name: "Hephaestus", id: "widget", containsWidget: true };
const port = async () => "8123";
const refuse = async () => assert.fail("Only the local target reads the port.");

await test("the plugin and the widget of each target allow only that target's origin", async () => {
	const expected = {
		production: { allowedDomains: ["https://hephaestus.build"], reasoning: "Why" },
		staging: { allowedDomains: ["https://staging.hephaestus.build"], reasoning: "Why" },
		local: {
			allowedDomains: ["none"],
			devAllowedDomains: ["http://localhost:8123"],
			reasoning: "Why",
		},
	};
	for (const [instance, networkAccess] of Object.entries(expected)) {
		const origin = await originOf(instance, plugin, port);
		const manifests = targetManifests(plugin, widget, instance, origin);
		assert.deepEqual(manifests.plugin.networkAccess, networkAccess, instance);
		assert.deepEqual(manifests.widget.networkAccess, networkAccess, instance);
		assert.equal(manifests.widget.id, "widget");
	}
});

await test("only the local target reads the server port, and an unknown target builds nothing", async () => {
	assert.equal(await originOf("staging", plugin, refuse), "https://staging.hephaestus.build");
	await assert.rejects(originOf("prod", plugin, port), /production, staging or local/u);
});
