import type { LlmModelScope } from "@/api/types.gen";

export const MODEL_SCOPE_LABELS = {
	SHARED: "Shared models",
	WORKSPACE: "Own provider",
} satisfies Record<LlmModelScope, string>;
