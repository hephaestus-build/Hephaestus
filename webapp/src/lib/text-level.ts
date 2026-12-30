import { createContext, use } from "react";

/** The nearest text slot sets how much detail a reference should show. */
export const TextLevel = createContext<"sentence" | "cell" | "title">("sentence");

export function useTextLevel() {
	return use(TextLevel);
}
