import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { recordedSession } from "../runtime/test/course-model.ts";
import { startCourseRuntime } from "../runtime/test/course-runtime.ts";
import {
	configureCourseModel,
	courseModelProbe,
	setSharedConversations,
	takePart,
} from "./lib/application-course.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { registerSlackApp, receivedCalls, slackSignature, slackTs } from "./lib/slack-turn.ts";
import { Person, SERVER_URL, eventually } from "./promises/server.ts";
import {
	FAKE_APP,
	FAKE_BOT_USER,
	FAKE_CHANNEL,
	FAKE_INSTALL_CODE,
	FAKE_MEMBER,
	FAKE_TEAM,
	type RecordedMessage,
	RecordedSlackLogin,
	slackFake,
} from "./slack-fake.ts";

const dm = "D0TURNROLL";
const question = "What size did we agree to ship?";
const direct = "Which decision did we make about the package?";
const decision = "We agreed to ship the smaller package.";
const correction = "What did we decide to leave out?";
const omitted = "Leave the example images out of the package.";

export class SlackCourseModel {
	failed = false;
	stage = "question";

	verify() {
		assert.equal(this.failed, false);
		assert.equal(this.stage, "done");
	}

	answer(raw: unknown) {
		return recordedSession(raw, (prompt, lastTool) => {
			if (this.stage === "direct") {
				assert.ok(prompt.includes(direct));
				this.stage = "find";
				return { name: "find", args: { kind: "slack.thread", filter: "package smaller" } };
			}
			if (this.stage === "question" || this.stage === "correction" || this.stage === "find") {
				if (this.stage === "find") {
					this.stage = "personal";
				} else {
					assert.ok(prompt.includes(this.stage === "question" ? question : correction));
					this.stage = this.stage === "question" ? "decision" : "correct";
				}
				const item = /item:[0-9]+/u.exec(
					this.stage === "personal" ? (lastTool ?? "") : prompt,
				)?.[0];
				assert.ok(item !== undefined);
				return { name: "open", args: { item, partType: "comment" } };
			}
			const opened = asRecord(parseJson(lastTool ?? ""), "open result");
			assert.equal(opened.state, "opened");
			const entries = asArray(opened.content, "messages").map((entry) =>
				asRecord(entry, "message"),
			);
			const source = entries.find(
				({ content }) =>
					typeof content === "string" && content.includes(decision) && content.includes(omitted),
			);
			assert.ok(source, "The decision and its qualification must come from the same message");
			const stamp = asString(source.partKey, "decision timestamp");
			assert.match(stamp, /^\d+\.\d{6}$/u);
			const link = `https://turnroll.slack.com/archives/${FAKE_CHANNEL}/p${stamp.replace(".", "")}`;
			if (this.stage === "personal") {
				this.stage = "done";
				return { name: "reply", args: { text: `${decision} ${link}` } };
			}
			if (this.stage === "correct") {
				this.stage = "direct";
				return `${omitted} ${link}`;
			}
			assert.equal(this.stage, "decision");
			this.stage = "correction";
			return `${decision} ${link}`;
		});
	}
}

async function connectSlackApp(owner: Person, place: string) {
	const { url, redirect } = await owner.connect(place, "SLACK");
	assert.equal(url.origin, "https://slack.com");
	assert.equal(url.pathname, "/oauth/v2/authorize");
	const callback = new URL("/api/oauth/callback/slack", SERVER_URL);
	callback.searchParams.set("state", asString(url.searchParams.get("state"), "Slack state"));
	callback.searchParams.set("code", FAKE_INSTALL_CODE);
	const landing = await redirect(callback);
	const id = asString(landing.searchParams.get("connectionId"), "connected Slack app");
	const connection = `${place}/connections/${id}`;
	const permissions = asRecord(
		await owner.json("GET", `${connection}/check`),
		"checked permissions",
	);
	assert.equal(permissions.accepted, true);
	assert.deepEqual(permissions.missingPermissions, []);
	await takePart(owner, place, connection);
	const channels = `${connection}/channels`;
	await owner.json("POST", channels, { channels: [{ nativeId: FAKE_CHANNEL }] });
	const channel = `${channels}/${FAKE_CHANNEL}`;
	await owner.json("PATCH", channel, { consent: "active" });
	async function readChannel() {
		const detail = asRecord(await owner.json("GET", channel), "channel detail");
		return asRecord(detail.channel, "channel");
	}
	const reading = await eventually("Slack confirmed the announcement", async () => {
		const state = await readChannel();
		return state.consent === "active" ? state : undefined;
	});
	if (reading.readersNotice === "not_posted") {
		await owner.json("POST", `${channels}/readers-notice`, { nativeIds: [FAKE_CHANNEL] });
	}
	await eventually("members were told who can read the thread", async () => {
		const state = await readChannel();
		return state.readersNotice === "posted" ? true : undefined;
	});
	return connection;
}

export function recordSlack(port: number) {
	const messages: RecordedMessage[] = [];
	const login = new RecordedSlackLogin();
	const { server } = slackFake(messages, login, courseModelProbe);
	const calls = async () => {
		const response = await fetch(`http://127.0.0.1:${port}/received`);
		return receivedCalls(await response.text());
	};
	let last = 0;
	function timestamp() {
		last = Math.max(Date.now(), last + 1);
		return slackTs(last);
	}
	async function ask(
		owner: Person,
		place: string,
		connection: string,
		registration: string,
		signingKey: string,
	) {
		const endpoint = new URL(`/webhooks/slack/${registration}`, SERVER_URL);
		assert.ok(["localhost", "127.0.0.1"].includes(endpoint.hostname));
		async function deliver(event: Record<string, unknown>, copies = 1, signed = true) {
			const seconds = Math.floor(Date.now() / 1000);
			const body = JSON.stringify({
				type: "event_callback",
				api_app_id: FAKE_APP,
				team_id: FAKE_TEAM.id,
				event_id: `Ev${randomUUID().replaceAll("-", "")}`,
				event_time: seconds,
				event,
			});
			for (let copy = 0; copy < copies; copy += 1) {
				const response = await fetch(endpoint, {
					method: "POST",
					redirect: "error",
					headers: {
						"content-type": "application/json",
						"x-slack-request-timestamp": String(seconds),
						"x-slack-signature": slackSignature(signed ? signingKey : randomUUID(), seconds, body),
					},
					body,
				});
				assert.equal(response.status, signed ? 202 : 401, "Slack event signature");
			}
		}
		const setup = await calls();
		const first = setup.length;
		const root = {
			channel: FAKE_CHANNEL,
			user: FAKE_MEMBER,
			ts: timestamp(),
			text: `${decision} ${omitted}`,
		};
		const channel = { type: "message", channel_type: "channel" };
		await deliver({ ...channel, ...root }, 1, false);
		messages.push(root);
		await deliver({ ...channel, ...root });
		const turn = {
			...root,
			thread_ts: root.ts,
			text: `<@${FAKE_BOT_USER}> ${question}`,
			ts: timestamp(),
		};
		messages.push(turn);
		await deliver({ ...channel, ...turn }, 2);
		const reply = await eventually("one answer in the original thread", async () => {
			const seen = await calls();
			return seen
				.slice(first)
				.find((c) => c.method === "chat.postMessage" && c.threadTs === root.ts && c.error === null);
		});
		assert.equal(reply.channel, FAKE_CHANNEL);
		assert.match(reply.text ?? "", /smaller/iu);
		assert.notEqual(reply.ts, null);
		const permalink = `https://turnroll.slack.com/archives/${FAKE_CHANNEL}/p${root.ts.replace(".", "")}`;
		assert.equal(reply.text?.includes(permalink), true);
		// Even an echo with an address must not start a second turn.
		await deliver({ ...channel, ...turn, ts: reply.ts, user: FAKE_BOT_USER });
		const before = { ...turn };
		turn.text = `<@${FAKE_BOT_USER}> ${correction}`;
		const edited = { user: FAKE_MEMBER, ts: timestamp() };
		await deliver({
			...channel,
			channel: FAKE_CHANNEL,
			subtype: "message_changed",
			message: { ...turn, edited },
			previous_message: before,
			event_ts: edited.ts,
		});
		await eventually("the answer was corrected in place", async () => {
			const seen = await calls();
			return seen
				.slice(first)
				.find(
					(c) =>
						c.method === "chat.update" &&
						c.ts === reply.ts &&
						c.channel === FAKE_CHANNEL &&
						/images/iu.test(c.text ?? "") &&
						c.error === null,
				);
		});
		// An older version can arrive under a new delivery ID after the correction.
		await deliver({ ...channel, ...before });
		// A personal question still gets its answer when the shared conversations are off.
		await setSharedConversations(owner, connection, false);
		const personal = { channel: dm, user: FAKE_MEMBER, ts: timestamp(), text: direct };
		messages.push(personal);
		await deliver({ type: "message", channel_type: "im", ...personal }, 2);
		const answer = await eventually("personal answer in Slack", async () => {
			const seen = await calls();
			return seen
				.slice(first)
				.find((c) => c.channel === dm && c.method === "chat.postMessage" && c.error === null);
		});
		assert.match(answer.text ?? "", /smaller/iu);
		assert.equal(answer.text?.includes(permalink), true);
		async function present(words: string) {
			const query = new URLSearchParams({ conversation: "main", query: words });
			const page = asRecord(
				await owner.json("GET", `${place}/conversations/search?${query}`),
				"private conversation",
			);
			return asArray(page.content, "matches").some(
				(m) => asRecord(m, "match").conversation === "main",
			);
		}
		for (const words of [direct, "smaller"]) {
			await eventually("the same exchange in the app", async () =>
				(await present(words)) ? true : undefined,
			);
		}
		assert.notEqual(answer.ts, null);
		messages.splice(messages.indexOf(personal), 1);
		await deliver(
			{
				type: "message",
				channel_type: "im",
				channel: dm,
				subtype: "message_deleted",
				deleted_ts: personal.ts,
				previous_message: personal,
				event_ts: timestamp(),
			},
			2,
		);
		await eventually("the answer to the deleted question was removed from Slack", async () => {
			const removed = await calls();
			return removed.find(
				(c) =>
					c.method === "chat.delete" && c.channel === dm && c.ts === answer.ts && c.error === null,
			);
		});
		for (const words of [direct, "smaller"]) {
			await eventually("the deleted exchange disappeared from the app", async () =>
				(await present(words)) ? undefined : true,
			);
		}
		const work = `${place}/work/slack/threads`;
		const results = asRecord(await owner.json("GET", `${work}?q=smaller`), "Slack threads");
		const rows = asArray(results.content, "matching threads");
		assert.equal(rows.length, 1);
		const item = asString(asRecord(rows[0], "decision thread").id, "item ID");
		const detail = `${work}/${encodeURIComponent(item)}`;
		const page = asRecord(await owner.json("GET", detail), "Slack work");
		const thread = asRecord(page.thread, "decision thread");
		const turns = asArray(thread.messages, "messages").map((m) => asRecord(m, "message"));
		assert.equal(turns.find((m) => m.id === root.ts)?.text, root.text);
		assert.equal(turns.find((m) => m.id === turn.ts)?.text, turn.text);
		const seen = await calls();
		const personalWrites = seen
			.slice(first)
			.filter((c) => c.channel === dm && c.method.startsWith("chat."));
		assert.deepEqual(
			personalWrites.map((c) => c.method),
			["chat.postMessage", "chat.delete"],
		);
		const writes = seen.slice(first).filter((c) => c.channel === FAKE_CHANNEL);
		assert.equal(
			writes.filter((c) => c.method === "chat.postMessage").length,
			1,
			"no unsolicited or duplicate post",
		);
		assert.ok(
			writes.some((c) => c.method === "reactions.add" && c.ts === turn.ts && c.error === null),
			"the question was acknowledged",
		);
		return detail;
	}
	async function link(owner: Person) {
		const redirect = owner.redirects();
		const start = await redirect(
			new URL("/api/auth/login?provider=slack&mode=link&returnTo=%2Fsettings", SERVER_URL),
		);
		assert.equal(start.pathname, "/api/oauth2/authorization/slack");
		const grant = await redirect(start);
		assert.equal(grant.origin, "https://slack.com");
		login.authorize(asString(grant.searchParams.get("nonce"), "Slack login nonce"));
		const callback = new URL("/api/login/oauth2/code/slack", SERVER_URL);
		callback.searchParams.set(
			"state",
			asString(grant.searchParams.get("state"), "Slack link state"),
		);
		callback.searchParams.set("code", "link");
		const linked = await redirect(callback);
		assert.equal(
			linked.pathname,
			"/settings",
			`Slack link failed (${linked.searchParams.get("code") ?? "no reason"})`,
		);
		const identities = asArray(await owner.json("GET", "/user/identities"), "identities");
		assert.ok(
			identities.some((value) => {
				const id = asRecord(value, "identity");
				return id.providerType === "SLACK" && id.subject === FAKE_MEMBER;
			}),
		);
	}
	async function remove(owner: Person, place: string, connection: string, detail: string) {
		const connections = asArray(await owner.json("GET", `${place}/connections`), "connections");
		const selected = connections
			.map((c) => asRecord(c, "connection"))
			.find((c) => `${place}/connections/${String(c.id)}` === connection);
		assert.ok(selected);
		await owner.json("DELETE", connection, undefined, {
			"if-match": asString(selected.etag, "connection etag"),
		});
		await eventually("Slack revoked the bot token", async () => {
			const seen = await calls();
			return seen.find((c) => c.method === "auth.revoke" && c.error === null && c.authorized);
		});
		const after = await owner.request("GET", `${connection}/check`);
		assert.equal(after.status, 404);
		const removed = await owner.request("GET", detail);
		assert.equal(removed.status, 404, "disconnected thread is gone");
	}
	return { server, ask, link, remove };
}

if (import.meta.main) {
	const port = Number(process.env.SLACK_RECORDING_PORT);
	assert.ok(Number.isInteger(port) && port > 0);
	assert.ok(["localhost", "127.0.0.1"].includes(new URL(SERVER_URL).hostname));
	const slack = recordSlack(port);
	slack.server.listen(port, "127.0.0.1");
	await once(slack.server, "listening");
	try {
		await using runtime = await startCourseRuntime(new SlackCourseModel());
		const owner = await Person.signIn("owner", { instanceAdmin: true });
		await owner.change("/admin/settings/silent-mode", { engaged: false });
		await slack.link(owner);
		const place = "/workspaces/slack-course";
		await owner.json("POST", "/workspaces", {
			workspaceSlug: "slack-course",
			displayName: "Slack Course",
		});
		await configureCourseModel(owner, place, port, ["CONVERSATION", "PRACTICE_REVIEW"]);
		const { registration, signingSecret: key } = await registerSlackApp(
			async (method, path, body) => owner.json(method, path, body),
			place,
			FAKE_APP,
		);
		const connection = await connectSlackApp(owner, place);
		const apps = asRecord(
			await owner.json("GET", `${place}/integration-apps`),
			"app registrations",
		);
		const selected = asArray(apps.apps, "apps")
			.map((a) => asRecord(a, "registration"))
			.find((a) => a.id === registration);
		assert.equal(selected?.connectionCount, 1);
		assert.equal(JSON.stringify(apps).includes(key), false);
		const detail = await slack.ask(owner, place, connection, registration, key);
		await slack.remove(owner, place, connection, detail);
		runtime.verify();
	} finally {
		slack.server.closeAllConnections();
		slack.server.close();
	}
}
