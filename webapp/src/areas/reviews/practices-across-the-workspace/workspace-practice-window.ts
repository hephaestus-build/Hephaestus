import type { PracticesAcrossWorkspaceWindow } from "@/api/types.gen";

export const WINDOW_VALUES = [
	"DAYS_7",
	"DAYS_30",
	"DAYS_90",
	"ALL_TIME",
] as const satisfies readonly PracticesAcrossWorkspaceWindow[];
export const DEFAULT_WINDOW: PracticesAcrossWorkspaceWindow = "DAYS_30";
