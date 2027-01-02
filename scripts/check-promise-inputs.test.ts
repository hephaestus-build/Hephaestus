import { strict as assert } from "node:assert";
import { test } from "node:test";

import { deadPatterns, unknownAddresses } from "./check-promise-inputs.ts";
import { Person } from "./promises/server.ts";
import { unnamedInputs } from "./promises/workspace-inputs.ts";

const operation = (method: string, properties: Record<string, unknown>) => ({
	method,
	route: "/workspaces/{workspaceSlug}/onboarding/me/ai-choice",
	name: `${method} /workspaces/{workspaceSlug}/onboarding/me/ai-choice`,
	parameters: [],
	body: { type: "object", properties },
});

void test("the check lists every input about which the promise tests know nothing", () => {
	const text = { type: "string" };
	assert.deepEqual(
		unnamedInputs([
			// A record, words of the person, and two new names.
			operation("PUT", { connectionId: text, title: text, firstNew: text }),
			operation("POST", { secondNew: text }),
		]),
		[
			"PUT /workspaces/{workspaceSlug}/onboarding/me/ai-choice body firstNew",
			"POST /workspaces/{workspaceSlug}/onboarding/me/ai-choice body secondNew",
		],
	);
});

void test("the check lists every address that the API does not have", () => {
	const source = `
		await owner.json("GET", \`\${place}/onboarding/settings?view=all\`);
		await owner.json("POST", \`\${place}/onboarding/settings\`);
		await owner.json(
			"GET",
			\`\${place}/onboarding/\${step}/gone\`,
		);
		await owner.json("GET", \`\${place}/mentoring/conversations/main/entries\`);
		await owner.json("GET", "/user/gone");
		const MAY = [\`GET \${HERE}/onboarding/settings\`, "PUT /onboarding/settings revision", "PUT /onboarding/settings gone"];
		const CORRECTIONS = { "GET /workspaces/{workspaceSlug}/onboarding/gone query kind": {} };
	`;
	assert.deepEqual(unknownAddresses(source), [
		`POST \${place}/onboarding/settings`,
		`GET \${place}/onboarding/\${step}/gone`,
		"GET /user/gone",
		"PUT /onboarding/settings gone",
		"GET /workspaces/{workspaceSlug}/onboarding/gone kind",
	]);
});

void test("the check lists each side of a choice that fits no address", () => {
	assert.deepEqual(
		deadPatterns(
			[/^\/(?:reviews\/(?:checks|gone)|runs)(?:\/|$)/u, /\/runs$|\/lost$/u],
			["/reviews/checks/{id}", "/runs"],
		),
		[String.raw`^\/reviews\/gone(?:\/|$)`, String.raw`\/lost$`],
	);
});

void test("a person asks no address that the API does not have", async () => {
	await assert.rejects(
		async () => Person.stranger().request("GET", "/workspaces/one/evaluation/traces/gone"),
		/openapi\.yaml has no GET \/workspaces\/one\/evaluation\/traces\/gone/u,
	);
});
