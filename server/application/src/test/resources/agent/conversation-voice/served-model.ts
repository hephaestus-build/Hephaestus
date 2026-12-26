import type { ModelRuntime } from "@earendil-works/pi-coding-agent";

import { isRecord } from "../../../../main/resources/agent/conversation-host-protocol.ts";
import type { ModelFactory } from "../../../../main/resources/agent/turn.ts";

/**
 * The models that answered one turn. Pi's own `responseModel` is absent both when the answer names the requested model
 * and when it names none, so this reads the provider's events.
 */
export class ServedModels {
	readonly #names = new Set<string>();
	#unnamed = false;

	/** Wraps `models`, so that each model call of the turn is noted here. */
	observe(models: ModelFactory): ModelFactory {
		return async (turnModel, token) => {
			const made = await models(turnModel, token);
			const { modelRuntime } = made;
			const stream = modelRuntime.streamSimple.bind(modelRuntime);
			modelRuntime.streamSimple = (model, context, options) => {
				let named = false;
				const answer = stream(model, context, {
					...options,
					onProviderStreamEvent: async (event, from) => {
						if (isRecord(event) && typeof event.model === "string" && event.model.trim() !== "") {
							named = true;
							this.#names.add(event.model);
						}
						await options?.onProviderStreamEvent?.(event, from);
					},
				});
				void this.#noteEnd(answer, () => named);
				return answer;
			};
			return made;
		};
	}

	/** Notes a complete answer without a name. A failed call gave no answer, so it misses no model. */
	async #noteEnd(
		answer: ReturnType<ModelRuntime["streamSimple"]>,
		named: () => boolean,
	): Promise<void> {
		const { stopReason } = await answer.result();
		if (!named() && stopReason !== "error" && stopReason !== "aborted") {
			this.#unnamed = true;
		}
	}

	/** The names, sorted and joined by commas, with `unknown` when an answer named none or no call was answered. */
	toString(): string {
		const names = [...this.#names].toSorted();
		return [...names, ...(this.#unnamed || names.length === 0 ? ["unknown"] : [])].join(",");
	}
}
