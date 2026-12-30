export const ACTIVITY_TONES = {
	open: "text-highlight",
	done: "text-foreground",
	closed: "text-muted-foreground",
	success: "text-success",
	danger: "text-destructive",
	attention: "text-warning",
	accent: "text-highlight",
	muted: "text-muted-foreground",
} as const;

export type ActivityTone = keyof typeof ACTIVITY_TONES;
