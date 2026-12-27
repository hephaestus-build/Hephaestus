import type { LlmConnection } from "@/api/types.gen";
import { LLM_API_PROTOCOL_LABELS } from "@/areas/ai-models/lib/llm-api-protocol-labels";
import {
	UNKNOWN_MODEL_PURPOSE_DEF,
	MODEL_PURPOSE_DEFS,
} from "@/areas/ai-models/vocabulary/model-purpose-defs";
import { ModelKindMark } from "@/areas/ai-models/vocabulary/ModelKindMark";
import { definitionFor } from "@/components/patterns/status/status-def";
import { andList } from "@/lib/text";

export interface LlmConnectionApiProps {
	connection: Pick<LlmConnection, "apiProtocol" | "purposes">;
}

// Both consoles share these marks; screen readers need one phrase for the model kinds.
export function LlmConnectionApi({ connection: { apiProtocol, purposes } }: LlmConnectionApiProps) {
	return (
		<span className="inline-flex min-w-0 items-center gap-2">
			<span aria-hidden className="inline-flex shrink-0 gap-1">
				{purposes.map((purpose) => (
					<ModelKindMark key={purpose} purpose={purpose} label="sr-only" />
				))}
			</span>
			<span className="min-w-0 truncate">{LLM_API_PROTOCOL_LABELS[apiProtocol].label}</span>
			<span className="sr-only">
				, for{" "}
				{andList.format(
					purposes.map(
						(purpose) =>
							definitionFor(MODEL_PURPOSE_DEFS, purpose, UNKNOWN_MODEL_PURPOSE_DEF).title,
					),
				)}
			</span>
		</span>
	);
}
