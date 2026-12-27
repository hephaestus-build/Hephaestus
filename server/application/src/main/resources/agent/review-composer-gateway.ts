import {
	PROXY_REFUSAL_HEADER,
	untilGatewayDecides,
	untilGatewayTakes,
} from "./gateway-connection.ts";
import {
	type Answer,
	type ModelSettings,
	PROTOCOL_PATHS,
	type Protocol,
	type Tool,
} from "./review-composer-model.ts";

/**
 * The composition routes and the model proxy of one `review_compose` run, as the gateway serves them. The server renders
 * each session and runs every tool; what it answers is checked here before the loop reads it.
 */

export type Destination = "ON_WORK" | "PRACTICE_PAGE" | "CONVERSATION";

export const DESTINATIONS: readonly Destination[] = ["ON_WORK", "PRACTICE_PAGE", "CONVERSATION"];

/** Why a destination ended without composed feedback, as the server's `CompositionStop` names it. */
export type Stop =
	| "NO_AI"
	| "BUDGET"
	| "DEADLINE"
	| "MODEL_REFUSED"
	| "CONTEXT_WINDOW"
	| "PUBLICATION_REFUSED"
	| "NO_DECISION"
	| "STEP_LIMIT"
	| "INPUTS_GONE"
	| "INPUTS_ERASED"
	| "PROVIDER"
	| "CAPACITY"
	| "UNEXPECTED";

const STOPS: readonly Stop[] = [
	"NO_AI",
	"BUDGET",
	"DEADLINE",
	"MODEL_REFUSED",
	"CONTEXT_WINDOW",
	"PUBLICATION_REFUSED",
	"NO_DECISION",
	"STEP_LIMIT",
	"INPUTS_GONE",
	"INPUTS_ERASED",
	"PROVIDER",
	"CAPACITY",
	"UNEXPECTED",
];

/** A cause that another attempt may compose past, which hands the run on; the server also observes routing. */
export type Passing = "DEADLINE" | "PROVIDER" | "CAPACITY" | "ROUTING_UNAVAILABLE" | "UNEXPECTED";

const PASSING: readonly Passing[] = [
	"DEADLINE",
	"PROVIDER",
	"CAPACITY",
	"ROUTING_UNAVAILABLE",
	"UNEXPECTED",
];

export interface Session {
	scope?: string;
	sessionId?: string;
	destination: Destination;
	model: ModelSettings;
	system: string;
	input: string;
	tools: Tool[];
	finish: string | null;
	nudge: string;
	accepted: boolean;
	fits: boolean;
	calls: number;
	publicationContext: string | null;
}

/** The next session, or the cause that stops every destination, with the composition's deadline. */
export interface Next {
	session: Session | null;
	unavailable: Stop | null;
	deadline: string;
	lastAttempt: boolean;
}

export type Ending = "STORED" | "RECOMPOSE" | "STOPPED";

export interface ToolAnswer {
	text: string;
	published: boolean;
	ending: Ending | null;
	stop: Stop | null;
}

/** How the run's gateway is reached: its composition routes, its model proxy and the headers that name the run. */
export interface Gateway {
	/** The run's composition routes, such as `http://server:8081/internal/agent/runs/<run>/composition`. */
	compositionUrl: string;
	/** The model proxy, such as `http://server:8081/internal/llm`. */
	proxyUrl: string;
	headers: Record<string, string>;
	fetch?: typeof fetch;
	/** The first pause after a provider failure; each later one doubles. */
	retryPauseMs?: number;
	/**
	 * Whether the loop sends a request again after a provider failure. Production retries; an eval turns it off, so
	 * that a provider failure ends the case after one call and is recorded as that case's failure.
	 */
	retryProviderFailures?: boolean;
	/** The driver aborts it on SIGTERM or when it may not renew the run's lease; the loop stops at its next await. */
	signal?: AbortSignal;
}

/** The composition cannot go on: the run lost its lease, or the server no longer holds the review's inputs. */
export class CompositionHaltError extends Error {
	readonly halt: "LEASE_LOST" | "INPUTS_GONE" | "INPUTS_ERASED";

	constructor(halt: "LEASE_LOST" | "INPUTS_GONE" | "INPUTS_ERASED") {
		super(halt);
		this.name = "CompositionHaltError";
		this.halt = halt;
	}
}

export interface Client {
	next: (
		finished: Iterable<Destination>,
		finishedSessions?: Iterable<string>,
	) => Promise<Next | null>;
	tool: (
		name: string,
		call: {
			scope?: string | undefined;
			sessionId?: string | undefined;
			destination: Destination;
			callId: string;
			arguments: unknown;
			publicationContext: string | null;
		},
		deadline: string,
	) => Promise<ToolAnswer>;
	stop: (reason: Stop | "COMPLETE") => Promise<void>;
	close: (
		stops: Map<Destination, Stop>,
		sessionStops?: Map<string, Stop>,
	) => Promise<Passing | null>;
	/**
	 * Sends one model call. While the gateway is busy the call is sent again, until the composition's deadline.
	 *
	 * @param deadline in epoch milliseconds
	 * @param sending called before each send, so that the caller can tell the call from the wait before it
	 */
	model: (
		protocol: Protocol,
		body: string,
		deadline: number,
		sending?: () => void,
	) => Promise<Answer>;
}

export function compositionClient(gateway: Gateway): Client {
	const transport = gateway.fetch ?? globalThis.fetch;
	const patience = gateway.signal ?? new AbortController().signal;
	// A refused connection reached no server: a call waits for the gateway while the run's lease lasts.
	const send: typeof fetch = async (input, init) =>
		untilGatewayTakes(async () => transport(input, init), patience);
	const headers = { ...gateway.headers, "content-type": "application/json" };

	async function post(path: string, body: unknown): Promise<Response> {
		const response = await send(gateway.compositionUrl + path, {
			method: "POST",
			headers,
			body: JSON.stringify(body),
			signal: gateway.signal,
		});
		if (response.status === 409) {
			throw new CompositionHaltError("LEASE_LOST");
		}
		if (response.status === 410) {
			const detail = await response.text();
			throw new CompositionHaltError(
				detail.includes("INPUTS_ERASED") ? "INPUTS_ERASED" : "INPUTS_GONE",
			);
		}
		if (!response.ok) {
			throw new Error(`The composition route ${path} answered ${response.status}`);
		}
		return response;
	}

	return {
		async next(finished, finishedSessions) {
			const response = await post("/next", {
				finished: [...finished],
				finishedSessions: finishedSessions && [...finishedSessions],
			});
			return response.status === 204 ? null : asNext(await json(response));
		},
		async tool(name, call, deadline) {
			const response = await post(`/tools/${encodeURIComponent(name)}`, { ...call, deadline });
			return asToolAnswer(await json(response));
		},
		async stop(reason) {
			await post("/stop", { reason });
		},
		async close(stops, sessionStops) {
			const response = await post("/close", {
				stops: Object.fromEntries(stops),
				sessionStops:
					sessionStops !== undefined && sessionStops.size > 0
						? Object.fromEntries(sessionStops)
						: undefined,
			});
			const answer = await json(response);
			if (!isRecord(answer)) {
				return fail("close");
			}
			const handedOn = answer.handedOn ?? null;
			return handedOn === null
				? null
				: (PASSING.find((cause) => cause === handedOn) ?? fail("hand-on cause"));
		},
		async model(protocol, body, deadline, sending) {
			let response: Response;
			try {
				response = await untilGatewayDecides(
					async () => {
						sending?.();
						return send(gateway.proxyUrl + PROTOCOL_PATHS[protocol], {
							method: "POST",
							headers,
							body,
							signal: gateway.signal,
						});
					},
					AbortSignal.any([patience, AbortSignal.timeout(Math.max(0, deadline - Date.now()))]),
				);
				gateway.signal?.throwIfAborted();
			} catch (error) {
				if (gateway.signal?.aborted === true) {
					throw error;
				}
				// A connection the gateway dropped is a provider failure the loop may retry.
				return { status: 503, body: "", refusal: null };
			}
			const text = await response.text().catch(() => "");
			const refusal = response.headers.get(PROXY_REFUSAL_HEADER);
			if (!(response.headers.get("content-type") ?? "").includes("text/event-stream")) {
				return { status: response.status, body: text, refusal };
			}
			if (response.status < 200 || response.status >= 300) {
				return { status: response.status, body: "", refusal };
			}
			// The gateway writes the recorded answer as the stream's last event; a stream without it is a failed call.
			const answer = answerEvent(text);
			return answer === null
				? { status: 502, body: "", refusal }
				: { status: response.status, body: answer, refusal };
		},
	};
}

// ------------------------------------------------------------ what the gateway answers

/** The event that carries a streamed call's recorded answer: `ComposerStreamAnswer.EVENT` on the server. */
export const ANSWER_EVENT = "hephaestus.answer";

/**
 * The data of the stream's answer event, or `null` when the stream has none. Only the stream's last event counts: the
 * gateway writes it after every event of the provider, so an earlier event of that name is not the gateway's.
 */
export function answerEvent(stream: string): string | null {
	const events = stream
		.replaceAll(/\r\n?/gu, "\n")
		.split(/\n\n+/u)
		.filter((event) => event.trim() !== "");
	const last = events.at(-1);
	if (last === undefined) {
		return null;
	}
	let name = "";
	const data: string[] = [];
	for (const line of last.split("\n")) {
		if (line.startsWith("event:")) {
			name = line.slice(6).trim();
		} else if (line.startsWith("data:")) {
			data.push(line.slice(5).replace(/^ /u, ""));
		}
	}
	return name === ANSWER_EVENT ? data.join("\n") : null;
}

async function json(response: Response): Promise<unknown> {
	const body: unknown = await response.json();
	return body;
}

// The server leaves a null field out of its JSON, so every nullable field below reads an absent value as null.

function asNext(value: unknown): Next {
	if (
		!isRecord(value) ||
		typeof value.deadline !== "string" ||
		typeof value.lastAttempt !== "boolean"
	) {
		return fail("next");
	}
	return {
		session:
			value.session === undefined || value.session === null
				? null
				: asSession(value.session, value.sessionId),
		unavailable: asStop(value.unavailable ?? null),
		deadline: value.deadline,
		lastAttempt: value.lastAttempt,
	};
}

function asSession(value: unknown, sessionId: unknown): Session {
	if (!isRecord(value) || !isRecord(value.model)) {
		return fail("session");
	}
	const { scope } = value;
	const key = /^[0-9a-f]{64}$/u;
	let identity: Pick<Session, "scope" | "sessionId"> = {};
	if (scope != null || sessionId != null) {
		if (
			typeof scope !== "string" ||
			!key.test(scope) ||
			typeof sessionId !== "string" ||
			!key.test(sessionId) ||
			value.destination === "ON_WORK"
		) {
			return fail("session key");
		}
		identity = { scope, sessionId };
	}
	const finish = value.finish ?? null;
	const publicationContext = value.publicationContext ?? null;
	if (
		!isDestination(value.destination) ||
		typeof value.system !== "string" ||
		typeof value.input !== "string" ||
		!Array.isArray(value.tools) ||
		!isNullableString(finish) ||
		typeof value.nudge !== "string" ||
		typeof value.accepted !== "boolean" ||
		typeof value.fits !== "boolean" ||
		typeof value.calls !== "number" ||
		!isNullableString(publicationContext)
	) {
		return fail("session");
	}
	const { model } = value;
	const reasoningEffort = model.reasoningEffort ?? null;
	const temperature = model.temperature ?? null;
	if (
		!isProtocol(model.protocol) ||
		typeof model.modelId !== "string" ||
		!isNullableString(reasoningEffort) ||
		typeof model.maxOutputTokens !== "number" ||
		!(temperature === null || typeof temperature === "number")
	) {
		return fail("session model");
	}
	return {
		...identity,
		destination: value.destination,
		model: {
			protocol: model.protocol,
			modelId: model.modelId,
			reasoningEffort,
			maxOutputTokens: model.maxOutputTokens,
			temperature,
		},
		system: value.system,
		input: value.input,
		tools: value.tools.map(asTool),
		finish,
		nudge: value.nudge,
		accepted: value.accepted,
		fits: value.fits,
		calls: value.calls,
		publicationContext,
	};
}

function asTool(value: unknown): Tool {
	if (
		!isRecord(value) ||
		typeof value.name !== "string" ||
		typeof value.description !== "string" ||
		!isRecord(value.parameters)
	) {
		return fail("tool");
	}
	return { name: value.name, description: value.description, parameters: value.parameters };
}

function asToolAnswer(value: unknown): ToolAnswer {
	if (!isRecord(value) || typeof value.text !== "string" || typeof value.published !== "boolean") {
		return fail("tool answer");
	}
	const ending = value.ending ?? null;
	if (!(ending === null || ending === "STORED" || ending === "RECOMPOSE" || ending === "STOPPED")) {
		return fail("tool ending");
	}
	return { text: value.text, published: value.published, ending, stop: asStop(value.stop ?? null) };
}

function asStop(value: unknown): Stop | null {
	if (value === null) {
		return null;
	}
	return STOPS.find((stop) => stop === value) ?? fail("stop");
}

function isDestination(value: unknown): value is Destination {
	return value === "ON_WORK" || value === "PRACTICE_PAGE" || value === "CONVERSATION";
}

function isProtocol(value: unknown): value is Protocol {
	return (
		value === "anthropic-messages" || value === "openai-completions" || value === "openai-responses"
	);
}

function isNullableString(value: unknown): value is string | null {
	return value === null || typeof value === "string";
}

function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

function fail(what: string): never {
	throw new Error(`The gateway answered an unreadable ${what}`);
}
