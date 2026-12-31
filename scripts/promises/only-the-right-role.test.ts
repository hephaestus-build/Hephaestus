/** Only the right role may change things: the server refuses everybody else, and at once when a role is taken away. */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { OPERATIONS } from "./api-description.ts";
import { notRefused } from "./routes.ts";
import { Person } from "./server.ts";
import { STAND_IN } from "./stand-in.ts";
import { accountOf, teamWorkspace } from "./state.ts";

const HERE = "/workspaces/{workspaceSlug}";

/**
 * What a member may change in a workspace: their own conversation, reviews, answers and settings, and the work of their team.
 * Only the author of the work may say whether a comment is posted. The requests here name no work, so the server test
 * `FeedbackPlanControllerIntegrationTest` proves the refusal of another member.
 */
const MEMBER_MAY = [
	`DELETE ${HERE}/conversation`,
	`DELETE ${HERE}/conversation/entries/{entryId}`,
	`DELETE ${HERE}/conversation/entries/{entryId}/vote`,
	`DELETE ${HERE}/mentor/notes/{id}`,
	`DELETE ${HERE}/mentoring-plans/{planId}/contact`,
	`DELETE ${HERE}/practices/feedback/{feedbackId}/response`,
	`DELETE ${HERE}/slack/me/personal-context`,
	`PATCH ${HERE}/conversation/turns/{turnId}/status`,
	`PATCH ${HERE}/conversations/{id}`,
	`PATCH ${HERE}/slack/me/preferences`,
	`POST ${HERE}/conversation/turns`,
	`POST ${HERE}/conversations`,
	`POST ${HERE}/my-reviews/{review}/runs/{run}/stop`,
	`POST ${HERE}/my-reviews/{review}/runs/{run}/targets/{target}/again`,
	`POST ${HERE}/practices/review-requests`,
	`POST ${HERE}/product-feedback`,
	`PUT ${HERE}/conversation/entries/{entryId}/vote`,
	`PUT ${HERE}/conversation/read`,
	`PUT ${HERE}/mentor/notes/{id}`,
	`PUT ${HERE}/mentoring-plans/{planId}/milestones/{milestone}`,
	`PUT ${HERE}/onboarding/me/ai-choice`,
	`PUT ${HERE}/onboarding/me/dismissal`,
	`PUT ${HERE}/onboarding/me/get-started`,
	`PUT ${HERE}/practices/feedback/{feedbackId}/response`,
	`PUT ${HERE}/practices/items/{itemId}/feedback-plan/sends/{sendKey}/posted`,
	`PUT ${HERE}/practices/items/{itemId}/feedback-plan/sends/{sendKey}/removal`,
	`PUT ${HERE}/slack/me/personal-context`,
];

/** What an admin of the workspace may not change, because it is for its owner. */
const ONLY_THE_OWNER = [
	`DELETE ${HERE}`,
	`DELETE ${HERE}/status/erasure`,
	`PATCH ${HERE}/passkey-policy`,
	`PUT ${HERE}/onboarding/settings`,
	`PUT ${HERE}/status/erasure`,
];

/** Features that the server of this suite runs without: it answers these like an address that does not exist. */
const NOT_HERE = /\/(?:outline|collections)(?:\/|$)/u;

/** The editor's own API takes no session of a browser, whatever the role. A member sends a board there. */
const FOR_THE_EDITOR = `${HERE}/host/`;

const offered = OPERATIONS.filter(
	({ route }) => !NOT_HERE.test(route) && !route.startsWith(FOR_THE_EDITOR),
);
const changes = offered.filter(
	({ method, name }) =>
		method !== "GET" &&
		// It would end the membership that the test is about.
		name !== `DELETE ${HERE}/members/me`,
);
const inTheWorkspace = changes.filter(({ route }) => route.startsWith(HERE));
/** What an instance admin does in a workspace, and its owner may not. */
const FOR_THE_INSTANCE_ADMIN = [
	`POST ${HERE}/connections/{connectionId}/provider-resource-cleanup/{cleanupId}/release`,
	`POST ${HERE}/members/owner`,
];
const ofTheInstance = offered.filter(
	({ route, name }) => route.startsWith("/admin/") || FOR_THE_INSTANCE_ADMIN.includes(name),
);

void test("only the right role may change things", { concurrency: true }, async (t) => {
	const [owner, admin, member] = await Promise.all([
		Person.signIn("owner"),
		Person.signIn("admin"),
		Person.signIn("member"),
	]);
	const { slug } = await teamWorkspace(STAND_IN, [
		{ person: owner, role: "OWNER" },
		{ person: admin, role: "ADMIN" },
		{ person: member, role: "MEMBER" },
	]);
	t.diagnostic(`${inTheWorkspace.length} changes, ${ofTheInstance.length} of the instance`);

	await Promise.all([
		t.test("a member changes only what is their own", async () => {
			assert.deepEqual(await notRefused(member, slug, inTheWorkspace), MEMBER_MAY);
		}),
		t.test("the owner of a workspace does nothing in the instance's administration", async () => {
			const inWorkspaces = ofTheInstance.filter(({ route }) => route.startsWith(HERE));
			assert.equal(inWorkspaces.length, FOR_THE_INSTANCE_ADMIN.length);
			assert.deepEqual(await notRefused(owner, slug, ofTheInstance), []);
		}),
		t.test(
			"an admin does nothing of the owner, and without the role nothing of an admin",
			async () => {
				await admin.json("GET", `/workspaces/${slug}/connections`);
				const forTheOwner = changes.filter(({ name }) => ONLY_THE_OWNER.includes(name));
				assert.equal(forTheOwner.length, ONLY_THE_OWNER.length);
				assert.deepEqual(await notRefused(admin, slug, forTheOwner), []);
				const promotion = await admin.request(
					"PUT",
					`/workspaces/${slug}/people/member.${await accountOf(member)}/membership`,
					{ role: "OWNER" },
				);
				assert.equal(promotion.status, 403, "an admin made somebody an owner");
				await owner.json(
					"PUT",
					`/workspaces/${slug}/people/member.${await accountOf(admin)}/membership`,
					{ role: "MEMBER" },
				);
				const { status } = await admin.request("GET", `/workspaces/${slug}/connections`);
				assert.equal(status, 403);
				assert.deepEqual(await notRefused(admin, slug, inTheWorkspace), MEMBER_MAY);
			},
		),
	]);
});
