/**
 * TEST ONLY. What the turn-roll drill sends the server as Slack and as the member's browser: a signed Events API
 * request, and the cookie that binds an install to the browser that started it.
 */
import { createHash, createHmac, randomUUID } from "node:crypto";
import { once } from "node:events";

import type { Api } from "./e2e-llm.ts";
import { asArray, asRecord, asString, parseJson } from "./json.ts";

/** Register a fresh app for the test workspace. The server must never return either credential. */
export async function registerSlackApp(api: Api, place: string, nativeAppId: string) {
	const clientSecret = randomUUID();
	const signingSecret = randomUUID();
	const app = asRecord(
		await api("POST", `${place}/integration-apps`, {
			kind: "SLACK",
			serverUrl: "https://slack.com",
			clientId: "slack-course",
			clientSecret,
			nativeAppId,
			signingSecret,
		}),
		"Slack app registration",
	);
	const result = JSON.stringify(app);
	if (result.includes(clientSecret) || result.includes(signingSecret)) {
		throw new Error("The registration response exposed a credential");
	}
	return { registration: asString(app.id, "Slack registration"), signingSecret };
}

/** One call that reached the fake, with what the drill asserts on. */
export interface ReceivedCall {
	peer?: string;
	/** When the fake answered the call, as an ISO 8601 instant. */
	at: string;
	method: string;
	/** Whether the call carried the bot token that the install handed out. */
	authorized: boolean;
	channel: string | null;
	threadTs: string | null;
	/** The `text` argument: what notifications show. */
	text: string | null;
	/** The text of every block that `chat.postMessage` carried: what the reader sees. */
	blocksText: string | null;
	/** The `ts` that `chat.postMessage` answered with. */
	ts: string | null;
	/** The Slack error that the fake answered with; null when it accepted the call. */
	error: string | null;
}

/** Slack's `v0` signature of a request: HMAC-SHA256 over `v0:<timestamp>:<body>`. */
export function slackSignature(secret: string, timestamp: number, body: string): string {
	return `v0=${createHmac("sha256", secret).update(`v0:${timestamp}:${body}`).digest("hex")}`;
}

/**
 * The Slack `ts` of a message sent at `at`, in milliseconds. The server answers no message from before its connection,
 * so a `ts` cut to the full second would date a message before an install of the same second.
 */
export function slackTs(at: number): string {
	return `${(at / 1000).toFixed(3)}000`;
}

/** The Events API delivery of a member's direct message to the app. */
export function directMessageEvent(message: {
	app: string;
	team: string;
	user: string;
	channel: string;
	text: string;
	ts: string;
	eventId: string;
}): string {
	return JSON.stringify({
		type: "event_callback",
		api_app_id: message.app,
		team_id: message.team,
		event_id: message.eventId,
		event_time: Math.floor(Number(message.ts)),
		event: {
			type: "message",
			channel_type: "im",
			channel: message.channel,
			user: message.user,
			text: message.text,
			ts: message.ts,
		},
	});
}

/** The OAuth state that the server put in the vendor URL of an install. */
export function installState(vendorUrl: string): string {
	const state = new URL(vendorUrl).searchParams.get("state");
	if (state === null || state === "") {
		throw new Error("the install's vendor URL carries no state");
	}
	return state;
}

/**
 * The cookie that the browser which started an install sends back with its callback: a hash of the state, under a
 * name made from the hash (`OAuthBrowserBinding`).
 */
export function installCookie(state: string): string {
	const hash = createHash("sha256").update(state).digest("hex");
	return `__Host-CONNECT_${hash.slice(0, 16)}=${hash}`;
}

/** What the Slack fake received, from its `GET /received`. */
export function receivedCalls(text: string): ReceivedCall[] {
	return asArray(parseJson(text), "received calls").map((entry) => {
		const call = asRecord(entry, "received call");
		const optional = (key: string) =>
			call[key] === null ? null : asString(call[key], `received call ${key}`);
		return {
			method: asString(call.method, "received call method"),
			at: asString(call.at, "received call at"),
			authorized: call.authorized === true,
			channel: optional("channel"),
			threadTs: optional("threadTs"),
			text: optional("text"),
			blocksText: optional("blocksText"),
			ts: optional("ts"),
			error: optional("error"),
			...(call.peer === undefined ? {} : { peer: asString(call.peer, "peer") }),
		};
	});
}

/** What the owner sees of the drill's one Slack turn, and the receipt that the outbox keeps of its reply. */
export interface SlackTurnState {
	status: string;
	answer: string;
	/** The `ts` that Slack gave the posted reply, once the server settled it. */
	replyTs: string | null;
	/** The delivery that the owner sees on the question (`SlackDelivery`); null before the server names one. */
	post: string | null;
}

/** The personal session uses the place and revision as the request ID for this turn. */
export function slackReceipt(row: string) {
	if (!row.trim()) {
		return null;
	}
	const receipt = asRecord(parseJson(row), "personal delivery");
	const place = asString(receipt.place, "Slack place");
	const revision = asString(receipt.revision, "Slack revision");
	return {
		requestId: `direct:${place}/${revision}`,
		replyTs: receipt.ts === null ? null : asString(receipt.ts, "Slack receipt ts"),
	};
}

/** The owner sees this delivery once Slack confirmed the post. */
const SLACK_DELIVERED = "DELIVERED";

/** The owner sees the reply as delivered, and `reply` is the post whose `ts` the outbox confirmed. */
export function slackReplyConfirmed(reply: ReceivedCall, turn: SlackTurnState | null): boolean {
	return turn?.post === SLACK_DELIVERED && reply.ts !== null && reply.ts === turn.replyTs;
}

/**
 * Why the server gave up on the Slack reply: the turn failed or stopped, or the owner sees a delivery that is neither
 * `PENDING` nor `DELIVERED`, before or after Slack accepted the post. Null while neither shows a failure.
 */
export function slackDeliveryFailure(state: SlackTurnState | null): string | null {
	if (state === null) {
		return null;
	}
	if (state.status === "FAILED" || state.status === "STOPPED") {
		return `the Slack turn is ${state.status}`;
	}
	if (state.post !== null && state.post !== "PENDING" && state.post !== SLACK_DELIVERED) {
		return `the owner sees the Slack delivery ${state.post}`;
	}
	return null;
}

/** How long the drill waits at the fake for a call when no post has arrived. */
export const SLACK_POLL_MS = 5000;
/** How long it waits for the server to settle a post that the fake accepted. */
export const SLACK_SETTLE_MS = 500;

/** What the wait for the Slack reply reads and what it uses for time. Each call gets a signal that aborts at the deadline. */
export interface SlackWatch {
	now: () => number;
	/** The calls from the `after`th on; resolves as soon as there is one, or after `timeoutMs`. */
	receive: (after: number, timeoutMs: number, signal: AbortSignal) => Promise<ReceivedCall[]>;
	snapshot: (signal: AbortSignal) => Promise<SlackTurnState | null>;
}

function summary(calls: readonly ReceivedCall[]): string {
	return JSON.stringify(
		calls.map(({ method, authorized, channel, error }) => ({ method, authorized, channel, error })),
	);
}

const isPost = (call: ReceivedCall) => call.method === "chat.postMessage";

/**
 * Waits until the fake accepted the reply's `chat.postMessage`, the outbox committed that post's `ts` for the answer of
 * this turn, and the owner sees the delivery as confirmed. The confirmation reaches the owner after the outbox has the
 * `ts`. The fake answers the moment a call arrives. After each wait the server's record is read, so a failed turn, a
 * failed or uncertain delivery, and a post that the fake refused, each end the wait at once, before and after the fake
 * accepted a post.
 *
 * The deadline bounds every call: each gets the time left as a signal that aborts it, which kills the process behind
 * it, and the wait returns at the deadline even for a call that ignores its signal. No call starts when no time is
 * left.
 */
export async function awaitSlackReply(
	deadline: number,
	watch: SlackWatch,
): Promise<{ reply: ReceivedCall; turn: SlackTurnState }> {
	const calls: ReceivedCall[] = [];
	let state: SlackTurnState | null = null;
	const expired = () =>
		new Error(
			`turn roll: the Slack reply did not settle by the deadline; the fake received ${summary(calls)}; the server has ${JSON.stringify(state)}`,
		);
	// Aborted when the wait settles, so no call outlives it.
	const settled = new AbortController();
	const bounded = async <T>(run: (signal: AbortSignal, left: number) => Promise<T>): Promise<T> => {
		const left = deadline - watch.now();
		if (left <= 0) {
			throw expired();
		}
		const expiry = new AbortController();
		const timer = setTimeout(() => {
			expiry.abort();
		}, left);
		const signal = AbortSignal.any([expiry.signal, settled.signal]);
		const over = (async () => {
			await once(signal, "abort");
			throw expired();
		})();
		try {
			return await Promise.race([run(signal, left), over]);
		} catch (error) {
			throw signal.aborted ? expired() : error;
		} finally {
			clearTimeout(timer);
		}
	};
	try {
		for (;;) {
			const accepted = calls.some(isPost);
			const fresh = await bounded(async (signal, left) =>
				watch.receive(
					calls.length,
					Math.min(accepted ? SLACK_SETTLE_MS : SLACK_POLL_MS, left),
					signal,
				),
			);
			calls.push(...fresh);
			const posts = calls.filter(isPost);
			const refused = posts.find((post) => post.error !== null);
			if (refused !== undefined) {
				throw new Error(
					`turn roll: the fake Slack refused the reply with ${String(refused.error)}`,
				);
			}
			state = await bounded(async (signal) => watch.snapshot(signal));
			const failure = slackDeliveryFailure(state);
			if (failure !== null) {
				throw new Error(`turn roll: the Slack reply failed: ${failure}`);
			}
			if (state?.status === "DONE") {
				const turn = state;
				const mine = posts.find((post) => slackReplyConfirmed(post, turn));
				if (mine !== undefined) {
					return { reply: mine, turn };
				}
			}
		}
	} finally {
		settled.abort();
	}
}

/** One line of evidence. A read that fails is named in its line. */
async function evidenceLine(name: string, read: () => Promise<string>): Promise<string> {
	try {
		return `turn roll: ${name}: ${await read()}`;
	} catch (error) {
		return `turn roll: ${name}: not read: ${error instanceof Error ? error.message : String(error)}`;
	}
}

/**
 * What the drill prints after a failed Slack reply: every call that the fake received, read again after the failure, and
 * the delivery status of the reply. It lists no text of a message. A read that fails hides neither the other line nor the
 * failure itself.
 */
export async function slackFailureEvidence(read: {
	calls: () => Promise<ReceivedCall[]>;
	servers: ReadonlyMap<string, string>;
	/** The row of `agent_action` as JSON, without its payload. */
	action: () => Promise<string>;
}): Promise<string[]> {
	return Promise.all([
		evidenceLine("the fake Slack received", async () => {
			const calls = await read.calls();
			return JSON.stringify(
				calls.map(({ at, method, authorized, error, peer }) => ({
					at,
					method,
					authorized,
					error,
					...(method === "chat.postMessage" && error !== null
						? { senderPod: read.servers.get(peer ?? "") ?? "unknown" }
						: {}),
				})),
			);
		}),
		evidenceLine("the reply's delivery status", async () => {
			const row = await read.action();
			return row.trim();
		}),
	]);
}
