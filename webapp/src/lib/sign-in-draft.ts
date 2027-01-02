import { z } from "zod";

// Validate before writing as well as after reading. A token or key must never cross the navigation.
const fields = z.union([
	z.object({
		address: z
			.string()
			.max(512)
			.refine((address) => {
				if (!URL.canParse(address)) {
					return false;
				}
				const url = new URL(address);
				return (
					url.protocol === "https:" && !url.username && !url.password && !url.search && !url.hash
				);
			}),
	}),
	z.object({
		serverUrl: z.string(),
		groupId: z.number().int().positive(),
		details: z.object({
			projectScope: z.enum(["ALL", "SELECTED"]),
			selectedProjectIds: z.array(z.number().int().positive()),
		}),
	}),
	z.object({
		scope: z.string().regex(/^(?:file:[A-Za-z0-9_-]{1,128}|folder:\d{1,30})$/u),
		workspaceVisible: z.boolean(),
	}),
]);
export type CredentialDraft = z.infer<typeof fields>;
const envelope = z.object({ time: z.number(), fields });
// oxlint-disable-next-line no-restricted-properties -- The draft expires in wall-clock time across navigation.
const now = () => Date.now();

export function saveDraft(key: string, draft: CredentialDraft) {
	const entry = envelope.safeParse({ time: now(), fields: draft });
	if (entry.success) {
		try {
			sessionStorage.setItem(key, JSON.stringify(entry.data));
		} catch {
			// Storage can be full. Never prevent the sign-in.
		}
	}
}

export function readDraft(stored: string) {
	try {
		const entry = envelope.safeParse(JSON.parse(stored)).data;
		if (entry) {
			const age = now() - entry.time;
			if (age >= 0 && age < 10 * 60_000) {
				return entry.fields;
			}
		}
	} catch {
		// A browser can hold an unreadable draft.
	}
	return null;
}
