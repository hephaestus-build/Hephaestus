import assert from "node:assert/strict";
import { test } from "node:test";

import { schemaFile, withoutDescriptions } from "./update-kubernetes-schemas.ts";

void test("a schema file has the name that kubeconform looks for", () => {
	assert.equal(schemaFile("v1", "Service"), "service-v1.json");
	assert.equal(schemaFile("apps/v1", "Deployment"), "deployment-apps-v1.json");
	assert.equal(schemaFile("rbac.authorization.k8s.io/v1", "Role"), "role-rbac-v1.json");
});

void test("a schema loses its texts and keeps a property that is called description", () => {
	assert.deepEqual(
		withoutDescriptions({
			description: "A text",
			properties: { description: { description: "A text", type: "string" } },
			oneOf: [{ description: "A text", required: ["description"] }],
		}),
		{
			properties: { description: { type: "string" } },
			oneOf: [{ required: ["description"] }],
		},
	);
});
