import assert from "node:assert/strict";
import { test } from "node:test";

// Every generated runtime copy must pass the same security test.
/* eslint-disable import/no-relative-parent-imports */
import { buildClientParams as extensionParams } from "../extension/src/api/core/params.gen.ts";
import { buildClientParams as figmaPluginParams } from "../figma-plugin/src/api/core/params.gen.ts";
import { buildClientParams as apiParams } from "../packages/sdk/src/generated/core/params.gen.ts";
/* eslint-enable import/no-relative-parent-imports */

for (const [name, buildClientParams] of [
	["sdk", apiParams],
	["extension", extensionParams],
	["figma-plugin", figmaPluginParams],
] as const) {
	for (const slot of ["body", "headers", "path", "query"] as const) {
		void test(`${name}: extra ${slot} keys cannot replace the parameter prototype`, () => {
			const result = buildClientParams(
				[{ q: "hello", [`$${slot}___proto__`]: { isAdmin: true } }],
				[{ args: [{ in: slot, key: "q" }] }],
			);
			const params = result[slot];
			assert.ok(params !== null && typeof params === "object");
			assert.equal(Object.getPrototypeOf(params), null);
			assert.equal(Reflect.get(params, "q"), "hello");
			assert.equal(Reflect.get(params, "isAdmin"), undefined);
		});
	}
}
