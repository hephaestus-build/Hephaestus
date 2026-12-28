import type { AssistantMessage } from "@earendil-works/pi-ai";

/** The server's detail when the attempt lost its lease (ProxyAttempt.ATTEMPT_ENDED). */
export const ATTEMPT_ENDED = "This attempt no longer holds its lease.";

const diagnostics = new Set([
	"openai_completions_failure",
	"openai_responses_failure",
	"anthropic_messages_failure",
]);
const transient = new Set([
	"CONNECTION_TIMEOUT",
	"CONNECTION_ERROR",
	"STREAM_INCOMPLETE",
	"STREAM_ERROR_EVENT",
	"FINISH_REASON_ERROR",
	"TOOL_CALL_INCOMPLETE",
]);

/** The Pi AI adapter records the underlying status before it converts it to a message. */
export function providerFailure(message: AssistantMessage) {
	const failure = message.diagnostics?.findLast(({ type }) => diagnostics.has(type));
	const kind = failure?.details?.kind;
	const http = kind === "HTTP_ERROR" ? failure?.details?.status : undefined;
	return {
		ended: http === 409 && message.errorMessage?.includes(ATTEMPT_ENDED) === true,
		retry:
			http === 429 ||
			(typeof http === "number" && http >= 500) ||
			(typeof kind === "string" && transient.has(kind)),
	};
}
