import { createContext, use } from "react";
import type { WorkOption } from "@/api/types.gen";

export const WorkOptionsContext = createContext<readonly WorkOption[]>([]);

export function useWorkOptions() {
	return use(WorkOptionsContext);
}
