import type { SilentMode } from "@/api/types.gen";

/**
 * Who changed silent mode last, as the words after "by". The server names an account by its number
 * only, which tells a reader nothing, so the number stays out of the text.
 */
export function silentModeActor(
	{ changedByAccountId }: SilentMode,
	readerId: string | undefined,
): string | undefined {
	if (changedByAccountId == null) {
		return undefined;
	}
	return String(changedByAccountId) === readerId ? "you" : "another instance admin";
}
