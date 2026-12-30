import { createContext, use } from "react";
import type { Tool, WorkType } from "@/api/types.gen";

/** A type of work with the tool that has it. */
export type WorkOption = WorkType & { provider: Tool["key"] };

export function workOptions(tools: readonly Tool[]): WorkOption[] {
	return tools.flatMap(({ key: provider, types }) => types.map((type) => ({ ...type, provider })));
}

export const WorkOptionsContext = createContext<readonly WorkOption[]>([]);

export function useWorkOptions() {
	return use(WorkOptionsContext);
}
