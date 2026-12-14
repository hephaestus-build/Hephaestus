import { isPairingId } from "./pairing.ts";

export interface SavedSession {
	pairingId: string;
	revision: number;
	accessOnly?: true;
	accessToken: string;
	refreshToken: string;
}

export interface SessionStore {
	read: () => Promise<SavedSession | undefined>;
	owns: (pairingId: string, revision?: number) => Promise<boolean>;
	write: (session: SavedSession, expectedRevision?: number) => Promise<boolean>;
	clear: (pairingId: string, revision?: number) => Promise<void>;
}

export function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null;
}

export function isText(value: unknown): value is string {
	return typeof value === "string" && value.length > 0;
}

export function hasSessionTokens(
	value: unknown,
): value is Pick<SavedSession, "accessToken" | "refreshToken"> {
	return isRecord(value) && isText(value.accessToken) && isText(value.refreshToken);
}

export function isSavedSession(value: unknown): value is SavedSession {
	return (
		isRecord(value) &&
		isPairingId(value.pairingId) &&
		isRevision(value.revision) &&
		(value.accessOnly === undefined || value.accessOnly === true) &&
		hasSessionTokens(value)
	);
}

export type StorageCommand =
	| { type: "session-load" }
	| { type: "session-store"; session: SavedSession; expectedRevision?: number }
	| { type: "session-check" | "session-clear"; pairingId: string; revision?: number };

export type SessionMessage =
	| ({ id: number } & StorageCommand)
	| { type: "open-pairing"; pairingId: string }
	| { type: "open-notice" };

export type StorageResult =
	| { type: "session-loaded"; session?: SavedSession }
	| { type: "session-stored" | "session-checked"; current: boolean }
	| { type: "session-cleared" | "session-storage-error" };

export type StorageReply = { id: number } & StorageResult;

function isRequestId(value: unknown): value is number {
	return typeof value === "number" && Number.isSafeInteger(value) && value > 0;
}

function isRevision(value: unknown): value is number {
	return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

function copySession({
	pairingId,
	revision,
	accessOnly,
	accessToken,
	refreshToken,
}: SavedSession): SavedSession {
	return {
		pairingId,
		revision,
		accessToken,
		refreshToken,
		...(accessOnly === true ? { accessOnly } : {}),
	};
}

export function parseSessionMessage(value: unknown): SessionMessage | undefined {
	if (!isRecord(value)) {
		return undefined;
	}
	if (value.type === "open-notice") {
		return { type: value.type };
	}
	if (value.type === "open-pairing" && isPairingId(value.pairingId)) {
		return { type: value.type, pairingId: value.pairingId };
	}
	const { type, id, pairingId, revision, expectedRevision, session } = value;
	if (!isRequestId(id)) {
		return undefined;
	}
	if (type === "session-load") {
		return { type, id };
	}
	if (
		(type === "session-clear" || type === "session-check") &&
		isPairingId(pairingId) &&
		(revision === undefined || isRevision(revision))
	) {
		return { type, id, pairingId, revision };
	}
	if (
		type === "session-store" &&
		isSavedSession(session) &&
		(expectedRevision === undefined || isRevision(expectedRevision))
	) {
		return { type, id, expectedRevision, session: copySession(session) };
	}
	return undefined;
}

export function parseStorageReply(value: unknown): StorageReply | undefined {
	if (!isRecord(value) || !isRequestId(value.id)) {
		return undefined;
	}
	const { type, id, session, current } = value;
	if (type === "session-loaded") {
		if (session === undefined || isSavedSession(session)) {
			return { type, id, session: session && copySession(session) };
		}
		return undefined;
	}
	if ("session" in value) {
		return undefined;
	}
	if ((type === "session-stored" || type === "session-checked") && typeof current === "boolean") {
		return { type, id, current };
	}
	if (type === "session-cleared" || type === "session-storage-error") {
		return { type, id };
	}
	return undefined;
}

export function createClientSessionStore(
	storage: Pick<ClientStorageAPI, "getAsync" | "setAsync" | "deleteAsync">,
	key: string,
): SessionStore {
	async function read() {
		const value: unknown = await storage.getAsync(key);
		return isSavedSession(value) ? copySession(value) : undefined;
	}
	async function owns(pairingId: string, revision?: number) {
		const current = await read();
		return (
			current?.pairingId === pairingId &&
			(revision === undefined || (current.revision === revision && current.accessOnly !== true))
		);
	}
	return {
		read,
		owns,
		async write(session, expectedRevision) {
			if (expectedRevision !== undefined) {
				const current = await read();
				if (current?.pairingId !== session.pairingId || current.revision !== expectedRevision) {
					return false;
				}
			}
			await storage.setAsync(key, copySession(session));
			return true;
		},
		async clear(pairingId, revision) {
			const current = await read();
			if (
				current?.pairingId === pairingId &&
				(revision === undefined || current.revision === revision)
			) {
				await storage.deleteAsync(key);
			}
		},
	};
}

export async function handleStorageCommand(
	store: SessionStore,
	command: StorageCommand,
): Promise<StorageResult> {
	switch (command.type) {
		case "session-load": {
			return { type: "session-loaded", session: await store.read() };
		}
		case "session-store": {
			return {
				type: "session-stored",
				current: await store.write(command.session, command.expectedRevision),
			};
		}
		case "session-check": {
			return {
				type: "session-checked",
				current: await store.owns(command.pairingId, command.revision),
			};
		}
		case "session-clear": {
			await store.clear(command.pairingId, command.revision);
			return { type: "session-cleared" };
		}
	}
}
