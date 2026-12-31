import assert from "node:assert/strict";
import { test } from "node:test";

import { hostEnvironment } from "./dev-kubernetes.ts";

const settings = {
	HEPHAESTUS_RUNTIME_URL: "http://127.0.0.1:8787",
	HEPHAESTUS_RUNTIME_TOKEN: "a".repeat(32),
};
await test("host development binds an explicit loopback runtime and keeps distinct callback ports", () => {
	const env = hostEnvironment({
		...settings,
		SERVER_PORT: "8090",
		HEPHAESTUS_RUNTIME_PORT: "8091",
	});
	assert.equal(env.MANAGEMENT_PORT, "9100");
	assert.equal(env.HEPHAESTUS_RUNTIME_PORT, "8091");
	assert.equal(env.HEPHAESTUS_RUNTIME_URL, settings.HEPHAESTUS_RUNTIME_URL);
	assert.equal(env.KUBECONFIG, undefined);
	assert.throws(
		() => hostEnvironment({ ...settings, HEPHAESTUS_RUNTIME_PORT: "8787" }),
		/must differ/u,
	);
	assert.throws(
		() => hostEnvironment({ ...settings, HEPHAESTUS_RUNTIME_TOKEN: "short" }),
		/token/u,
	);
	for (const url of [
		"",
		"http://example.org:8787",
		"http://127.0.0.1:8787@evil.invalid",
		"http://127.0.0.1:65536",
		"http://127.0.0.1:8787/path",
		"http://0.0.0.0:8787",
	]) {
		assert.throws(() => hostEnvironment({ ...settings, HEPHAESTUS_RUNTIME_URL: url }));
	}
});
