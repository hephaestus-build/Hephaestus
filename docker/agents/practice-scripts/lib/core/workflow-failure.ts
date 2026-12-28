import type { Failure } from "../../host/contract.ts";
import { isJsonObject } from "./json.ts";

const position = /workflow:\/\/\/(?<place>[^\s():]+:\d+:\d+)/u;

export function workflowFailure(error: unknown, fallback?: string): Failure {
	const cause: unknown = error instanceof Error ? error.cause : undefined;
	const here = error instanceof Error ? position.exec(error.stack ?? "")?.groups?.place : undefined;
	if (isJsonObject(cause) && typeof cause.message === "string") {
		switch (cause.reason) {
			case "NOT_CAPTURED":
			case "NOT_READ":
			case "NO_ACCESS":
			case "MODEL_FAILED":
			case "TIME":
			case "BUDGET":
			case "LIMIT":
			case "WORKFLOW_FAILED": {
				return {
					reason: cause.reason,
					message: cause.message.slice(0, 2000).toWellFormed(),
					at: typeof cause.at === "string" ? cause.at : (here ?? fallback),
				};
			}
			default: {
				throw new Error("default case");
			}
		}
	}
	return {
		reason: "WORKFLOW_FAILED",
		message: (error instanceof Error ? error.message : String(error)).slice(0, 2000).toWellFormed(),
		at: here ?? fallback,
	};
}

export const errorWith = (failure: Failure) => new Error(failure.message, { cause: failure });
