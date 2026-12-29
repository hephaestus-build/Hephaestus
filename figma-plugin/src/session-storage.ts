import { isPairingId } from "./pairing.ts";

export interface SavedSession {
	pairingId: string;
	revision: number;
	// This revision has already been selected for a refresh request.
	spent?: true;
	refreshToken: string;
}

export interface SessionOwner {
	pairingId: string;
	revision: number;
}

export interface SessionStore {
	read: (after?: SessionOwner) => Promise<SavedSession | undefined>;
	owns: (pairingId: string, revision?: number) => Promise<boolean>;
	spend: (pairingId: string, revision: number) => Promise<boolean>;
	release: (session: SavedSession) => Promise<boolean>;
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
): value is { accessToken: string; refreshToken: string } {
	return isRecord(value) && isText(value.accessToken) && isText(value.refreshToken);
}

export function isSavedSession(value: unknown): value is SavedSession {
	return (
		isRecord(value) &&
		isPairingId(value.pairingId) &&
		isRevision(value.revision) &&
		(value.spent === undefined || value.spent === true) &&
		isText(value.refreshToken)
	);
}

export type StorageCommand =
	| { type: "session-load"; after?: SessionOwner }
	| { type: "session-store"; session: SavedSession; expectedRevision?: number }
	| { type: "session-spend"; pairingId: string; revision: number }
	| { type: "session-release"; session: SavedSession }
	| { type: "session-check" | "session-clear"; pairingId: string; revision?: number };

export type SessionMessage =
	| ({ id: number } & StorageCommand)
	| { type: "open-pairing"; pairingId: string }
	| { type: "open-notice" };

export type StorageResult =
	| { type: "session-loaded"; session?: SavedSession }
	| {
			type: "session-stored" | "session-checked" | "session-spent" | "session-released";
			current: boolean;
	  }
	| { type: "session-cleared" | "session-storage-error" };

export type StorageReply = { id: number } & StorageResult;

function isRequestId(value: unknown): value is number {
	return typeof value === "number" && Number.isSafeInteger(value) && value > 0;
}

function isRevision(value: unknown): value is number {
	return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

function copySession({ pairingId, revision, spent, refreshToken }: SavedSession): SavedSession {
	return {
		pairingId,
		revision,
		refreshToken,
		...(spent === true ? { spent } : {}),
	};
}

function parseLoad(id: number, after: unknown): SessionMessage | undefined {
	if (after === undefined) {
		return { type: "session-load", id };
	}
	if (isRecord(after) && isPairingId(after.pairingId) && isRevision(after.revision)) {
		return {
			type: "session-load",
			id,
			after: { pairingId: after.pairingId, revision: after.revision },
		};
	}
	return undefined;
}

function parseWrite(
	type: "session-store" | "session-release",
	id: number,
	session: unknown,
	expectedRevision: unknown,
): SessionMessage | undefined {
	if (!isSavedSession(session)) {
		return undefined;
	}
	if (type === "session-release") {
		return { type, id, session: copySession(session) };
	}
	if (expectedRevision === undefined || isRevision(expectedRevision)) {
		return { type, id, expectedRevision, session: copySession(session) };
	}
	return undefined;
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
		return parseLoad(id, value.after);
	}
	if (type === "session-spend" && isPairingId(pairingId) && isRevision(revision)) {
		return { type, id, pairingId, revision };
	}
	if (
		(type === "session-clear" || type === "session-check") &&
		isPairingId(pairingId) &&
		(revision === undefined || isRevision(revision))
	) {
		return { type, id, pairingId, revision };
	}
	if (type === "session-store" || type === "session-release") {
		return parseWrite(type, id, session, expectedRevision);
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
	if (
		(type === "session-stored" ||
			type === "session-checked" ||
			type === "session-spent" ||
			type === "session-released") &&
		typeof current === "boolean"
	) {
		return { type, id, current };
	}
	if (type === "session-cleared" || type === "session-storage-error") {
		return { type, id };
	}
	return undefined;
}

export function createClientSessionStore(
	storage: {
		getAsync: (key: string) => Promise<unknown>;
		setAsync: (key: string, value: unknown) => Promise<void>;
		deleteAsync: (key: string) => Promise<void>;
		keysAsync: () => Promise<string[]>;
	},
	key: string,
): SessionStore {
	let pending = Promise.resolve();

	async function serial<T>(operation: () => Promise<T>): Promise<T> {
		// oxlint-disable-next-line promise/prefer-await-to-then -- Queue the next operation before yielding.
		const result = pending.then(operation);
		// oxlint-disable-next-line promise/prefer-await-to-then -- A failed operation must not hold the queue.
		pending = result.then(() => undefined).catch(() => undefined);
		return result;
	}

	const prefix = (pairingId: string) => `${key}:${pairingId}:`;
	const revisionKey = ({ pairingId, revision }: SessionOwner) => `${prefix(pairingId)}${revision}`;
	const closedKey = (pairingId: string) => `${prefix(pairingId)}closed`;

	async function owner() {
		const value: unknown = await storage.getAsync(key);
		if (!isRecord(value)) {
			return;
		}
		if ("accessToken" in value || "refreshToken" in value) {
			await storage.deleteAsync(key);
			return;
		}
		return isPairingId(value.pairingId) ? value.pairingId : undefined;
	}

	async function isOpen(pairingId: string) {
		return (await owner()) === pairingId && (await storage.getAsync(closedKey(pairingId))) !== true;
	}

	async function revisions(pairingId: string) {
		const base = prefix(pairingId);
		const keys = await storage.keysAsync();
		return keys.filter((name) => name.startsWith(base) && /^\d+$/u.test(name.slice(base.length)));
	}

	async function latestRevision(pairingId: string) {
		const names = await revisions(pairingId);
		const offset = prefix(pairingId).length;
		let revision = -1;
		for (const name of names) {
			revision = Math.max(revision, Number(name.slice(offset)));
		}
		return revision;
	}

	async function latest(pairingId: string) {
		const revision = await latestRevision(pairingId);
		if (revision === -1) {
			return;
		}
		const name = revisionKey({ pairingId, revision });
		const value: unknown = await storage.getAsync(name);
		if (isRecord(value) && "accessToken" in value) {
			await storage.deleteAsync(name);
			return;
		}
		return isSavedSession(value) && value.pairingId === pairingId && value.revision === revision
			? copySession(value)
			: undefined;
	}

	async function read(after?: SessionOwner) {
		const pairingId = await owner();
		if (
			pairingId === undefined ||
			(after && after.pairingId !== pairingId) ||
			!(await isOpen(pairingId))
		) {
			return;
		}
		const current = await latest(pairingId);
		return after &&
			(current === undefined || current.revision <= after.revision || current.spent === true)
			? undefined
			: current;
	}

	async function write(session: SavedSession, expectedRevision?: number) {
		const { pairingId, revision, spent } = session;
		if (spent === true) {
			return false;
		}
		const name = revisionKey(session);
		if (expectedRevision === undefined) {
			const previous = await owner();
			if (revision !== 0 || (await read()) !== undefined) {
				return false;
			}
			await storage.setAsync(name, copySession(session));
			if ((await read()) !== undefined) {
				await storage.deleteAsync(name);
				return false;
			}
			await storage.setAsync(key, { pairingId });
			if (previous !== undefined && previous !== pairingId) {
				await storage.deleteAsync(closedKey(previous));
				const names = await revisions(previous);
				await Promise.all(
					names.map(async (previousName) => {
						const value: unknown = await storage.getAsync(previousName);
						if (isRecord(value) && !("refreshToken" in value)) {
							await storage.deleteAsync(previousName);
						}
					}),
				);
			}
			return true;
		}
		if (revision !== expectedRevision + 1 || !(await isOpen(pairingId))) {
			return false;
		}
		if ((await latestRevision(pairingId)) !== expectedRevision) {
			return false;
		}
		// Only the server's rotating reply has a new secret. A late clear addresses its old revision.
		await storage.setAsync(name, copySession(session));
		if (!(await isOpen(pairingId))) {
			await storage.deleteAsync(name);
			return false;
		}
		await storage.deleteAsync(revisionKey({ pairingId, revision: expectedRevision }));
		return true;
	}

	return {
		read: async (after) => serial(async () => read(after)),
		owns: async (pairingId, revision) =>
			serial(async () => {
				if (!(await isOpen(pairingId))) {
					return false;
				}
				if (revision === undefined) {
					return true;
				}
				const current = await latest(pairingId);
				return current?.revision === revision && current.spent !== true;
			}),
		spend: async (pairingId, revision) =>
			serial(async () => {
				if (!(await isOpen(pairingId))) {
					return false;
				}
				const current = await latest(pairingId);
				if (current?.revision !== revision || current.spent === true) {
					return false;
				}
				await storage.setAsync(revisionKey(current), copySession({ ...current, spent: true }));
				return true;
			}),
		release: async ({ pairingId, revision, refreshToken }) =>
			serial(async () => {
				if (!(await isOpen(pairingId))) {
					return false;
				}
				const current = await latest(pairingId);
				if (
					current?.revision !== revision ||
					current.spent !== true ||
					current.refreshToken !== refreshToken
				) {
					return false;
				}
				await storage.setAsync(revisionKey(current), { pairingId, revision, refreshToken });
				return true;
			}),
		write: async (session, expectedRevision) =>
			serial(async () => write(session, expectedRevision)),
		clear: async (pairingId, revision) =>
			serial(async () => {
				if (revision !== undefined) {
					const cleared = { pairingId, revision };
					if ((await owner()) === pairingId) {
						// Leave the revision so a load cannot fall back to an older secret.
						await storage.setAsync(revisionKey(cleared), cleared);
					} else {
						await storage.deleteAsync(revisionKey(cleared));
					}
					return;
				}
				if ((await owner()) === pairingId) {
					await storage.setAsync(closedKey(pairingId), true);
				}
				const names = await revisions(pairingId);
				await Promise.all(names.map(async (name) => storage.deleteAsync(name)));
			}),
	};
}

export async function handleStorageCommand(
	store: SessionStore,
	command: StorageCommand,
): Promise<StorageResult> {
	switch (command.type) {
		case "session-load": {
			return { type: "session-loaded", session: await store.read(command.after) };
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
		case "session-spend": {
			return {
				type: "session-spent",
				current: await store.spend(command.pairingId, command.revision),
			};
		}
		case "session-release": {
			return { type: "session-released", current: await store.release(command.session) };
		}
		case "session-clear": {
			await store.clear(command.pairingId, command.revision);
			return { type: "session-cleared" };
		}
	}
}
