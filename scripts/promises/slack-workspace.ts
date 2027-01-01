/** A Slack workspace that an owner connected, and a member of it who writes to Hephaestus. */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";

import { asRecord, asString } from "../lib/json.ts";
import {
	directMessageEvent,
	registerSlackApp,
	installCookie,
	installState,
	slackSignature,
	slackTs,
} from "../lib/slack-turn.ts";
import { type Person, SERVER_URL } from "./server.ts";

/** An ID as Slack writes them. */
const slackId = (kind: "T" | "U" | "D" | "Ev") =>
	`${kind}${randomUUID().replaceAll("-", "").slice(0, 10).toUpperCase()}`;

/**
 * Connects a new Slack workspace, and returns a person in it who has no account at Hephaestus: their conversation with
 * the app, and how they write in it. When nothing holds the instance, Hephaestus answers a message with the request to sign in.
 */
export async function connectSlack(owner: Person, place: string) {
	const team = slackId("T");
	const app = `A${team.slice(1)}`;
	const { registration, signingSecret: secret } = await registerSlackApp(
		async (method, path, body) => owner.json(method, path, body),
		place,
		app,
	);
	const started = asRecord(
		await owner.json("POST", `${place}/connections`, { kind: "SLACK" }),
		"the start of the install",
	);
	const page = asString(asRecord(started.nextAction, "the next step").url, "install page");
	const state = installState(page);
	const installed = await fetch(
		`${SERVER_URL}/api/oauth/callback/slack?${new URLSearchParams({ code: team, state })}`,
		{ headers: { accept: "application/json", cookie: installCookie(state) }, redirect: "manual" },
	);
	assert.ok(installed.status < 400, `the install ended with ${installed.status}`);

	const user = slackId("U");
	const channel = slackId("D");
	const write = async (text: string) => {
		const now = Date.now();
		const body = directMessageEvent({
			app,
			team,
			user,
			channel,
			text,
			ts: slackTs(now),
			eventId: slackId("Ev"),
		});
		const seconds = Math.floor(now / 1000);
		const { status } = await fetch(`${SERVER_URL}/webhooks/slack/${registration}`, {
			method: "POST",
			headers: {
				"content-type": "application/json",
				"x-slack-request-timestamp": String(seconds),
				"x-slack-signature": slackSignature(secret, seconds, body),
			},
			body,
		});
		assert.equal(status, 202, "the server refused a message from Slack");
	};
	return { team, channel, write };
}
