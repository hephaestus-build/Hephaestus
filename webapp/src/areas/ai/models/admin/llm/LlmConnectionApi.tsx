import type { LlmConnection } from "@/api/types.gen";
import { LLM_API_PROTOCOL_LABELS } from "@/areas/ai/models/forms/llm-api-protocol-labels";

export interface LlmConnectionApiProps {
	connection: Pick<LlmConnection, "apiProtocol">;
}

export function LlmConnectionApi({ connection: { apiProtocol } }: LlmConnectionApiProps) {
	return <span className="min-w-0 truncate">{LLM_API_PROTOCOL_LABELS[apiProtocol].label}</span>;
}
