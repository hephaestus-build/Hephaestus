import type { HostWorkspace } from "./api/types.gen.ts";
import { isHostFrame } from "./bridge.ts";
import { createHostSession, PairingExpiredError, type SessionState } from "./host-session.ts";
import { formatUserCode, pairingLink } from "./pairing.ts";
import { HEPHAESTUS_ORIGIN, NOTICE_LINK } from "./session-origin.ts";
import {
	isRecord,
	parseStorageReply,
	type SessionMessage,
	type SessionStore,
	type StorageCommand,
	type StorageReply,
} from "./session-storage.ts";

function post(message: SessionMessage) {
	window.parent.postMessage({ pluginMessage: message }, "*");
}

export const STORAGE_TIMEOUT_MS = 5000;

function panelStore(): SessionStore {
	let next = 0;
	const requests = new Map<number, (reply: StorageReply) => void>();
	window.addEventListener("message", (event: MessageEvent<unknown>) => {
		if (!isHostFrame(event.source, window) || !isRecord(event.data)) {
			return;
		}
		const reply = parseStorageReply(event.data.pluginMessage);
		if (reply) {
			requests.get(reply.id)?.(reply);
			requests.delete(reply.id);
		}
	});

	async function ask(command: StorageCommand) {
		next += 1;
		const id = next;
		let timer: ReturnType<typeof setTimeout> | undefined;
		// oxlint-disable-next-line promise/avoid-new -- Adapt the matching Figma bridge reply to a promise.
		const reply = new Promise<StorageReply>((resolve, reject) => {
			requests.set(id, resolve);
			timer = setTimeout(
				() => reject(new Error("Figma did not answer the storage request.")),
				STORAGE_TIMEOUT_MS,
			);
		});
		try {
			post({ id, ...command });
			return await reply;
		} finally {
			clearTimeout(timer);
			requests.delete(id);
		}
	}

	return {
		async read(after) {
			const reply = await ask({ type: "session-load", after });
			if (reply.type !== "session-loaded") {
				throw new Error("Figma could not load the connection.");
			}
			const { session } = reply;
			if (
				after &&
				session &&
				(session.pairingId !== after.pairingId ||
					session.revision <= after.revision ||
					session.spent === true)
			) {
				throw new Error("Figma did not return a newer connection.");
			}
			return session;
		},
		async owns(pairingId, revision) {
			const reply = await ask({ type: "session-check", pairingId, revision });
			if (reply.type !== "session-checked") {
				throw new Error("Figma could not check the connection.");
			}
			return reply.current;
		},
		async spend(pairingId, revision) {
			const reply = await ask({ type: "session-spend", pairingId, revision });
			if (reply.type !== "session-spent") {
				throw new Error("Figma could not mark the refresh token as spent.");
			}
			return reply.current;
		},
		async release(session) {
			const reply = await ask({ type: "session-release", session });
			if (reply.type !== "session-released") {
				throw new Error("Figma could not clear the refresh token's spent mark.");
			}
			return reply.current;
		},
		async write(session, expectedRevision) {
			const reply = await ask({ type: "session-store", session, expectedRevision });
			if (reply.type !== "session-stored") {
				throw new Error("Figma could not save the connection.");
			}
			return reply.current;
		},
		async clear(pairingId, revision) {
			const reply = await ask({ type: "session-clear", pairingId, revision });
			if (reply.type !== "session-cleared") {
				throw new Error("Figma could not clear the connection.");
			}
		},
	};
}

export async function wait(delay: number, signal: AbortSignal): Promise<void> {
	signal.throwIfAborted();
	// oxlint-disable-next-line promise/avoid-new -- Adapt a cancelable browser timer to the clock port.
	return new Promise((resolve) => {
		const finish = () => {
			clearTimeout(timer);
			signal.removeEventListener("abort", finish);
			resolve();
		};
		const timer = setTimeout(finish, delay);
		signal.addEventListener("abort", finish, { once: true });
	});
}

interface SessionControls {
	status: Pick<HTMLParagraphElement, "textContent">;
	action: Pick<HTMLButtonElement, "textContent" | "hidden" | "disabled" | "addEventListener">;
	link: Pick<HTMLAnchorElement, "textContent" | "hidden" | "href" | "addEventListener">;
	signOut: Pick<HTMLButtonElement, "hidden" | "addEventListener">;
	/** The member's workspaces once connected, `undefined` whenever the connection is not usable. */
	showWorkspaces: (workspaces: readonly HostWorkspace[] | undefined) => void;
}

export function mountSession({ status, action, link, signOut, showWorkspaces }: SessionControls) {
	let state: SessionState = { kind: "disconnected" };
	const session = createHostSession({
		origin: HEPHAESTUS_ORIGIN,
		fetch: globalThis.fetch,
		store: panelStore(),
		crypto: globalThis.crypto,
		now: Date.now,
		wait,
		onState: (next) => {
			const previous = state;
			state = next;
			// A check in the middle of a session (a refresh after a 401) keeps what the panel shows.
			if (next.kind !== "connected" && next.kind !== "checking") {
				showWorkspaces(undefined);
			}
			if (!canRetryCheck()) {
				// The next connection can be another account: the answer of this check is no longer about it.
				check = undefined;
				if (next.kind !== "signing-out") {
					workspaces = undefined;
				}
			}
			if (next.kind === "approval" && previous.kind === "connecting") {
				post({ type: "open-pairing", pairingId: next.pairingId });
			}
			render();
		},
	});
	let restoreFailed = false;
	/** The check that runs for this connection. One that started before the connection ended is dropped. */
	let check: object | undefined;
	/** The last workspaces of this connection, for a sign-out that Hephaestus refuses. */
	let workspaces: readonly HostWorkspace[] | undefined;
	let checkFailure = false;

	function render() {
		action.hidden = false;
		action.disabled = false;
		link.hidden = true;
		signOut.hidden = true;
		if (restoreFailed) {
			status.textContent = "We could not read your connection from Figma.";
			action.textContent = "Try again";
			return;
		}
		if (checkFailure && canRetryCheck()) {
			status.textContent = "We could not check your connection. Try again.";
			action.textContent = "Try again";
			signOut.hidden = false;
			return;
		}
		switch (state.kind) {
			case "disconnected": {
				status.textContent = "";
				action.textContent = "Connect to Hephaestus";
				break;
			}
			case "reconnect": {
				status.textContent =
					state.pairingChanged === true
						? "Your connection changed while you were connecting. Select Reconnect to try again."
						: "You were signed out. Reconnect to continue.";
				action.textContent = "Reconnect";
				break;
			}
			case "connecting": {
				status.textContent = "Connecting…";
				action.hidden = true;
				break;
			}
			case "checking": {
				status.textContent = "Checking connection…";
				action.hidden = true;
				signOut.hidden = false;
				break;
			}
			case "approval": {
				status.textContent = `Choose ${formatUserCode(state.userCode)} in Hephaestus.`;
				link.href = pairingLink(HEPHAESTUS_ORIGIN, state.pairingId);
				link.textContent = "Open pairing request";
				link.hidden = false;
				action.textContent = "Cancel connection";
				break;
			}
			case "connected": {
				status.textContent = "Connected to Hephaestus";
				action.textContent = "Sign out";
				break;
			}
			case "notice": {
				status.textContent =
					"Open Hephaestus in your browser to finish the notice, then try again.";
				link.href = NOTICE_LINK;
				link.textContent = "Open Hephaestus";
				link.hidden = false;
				action.textContent = "Try again";
				action.disabled = check !== undefined;
				signOut.hidden = false;
				break;
			}
			case "signing-out": {
				status.textContent = "Signing out…";
				action.hidden = true;
				break;
			}
		}
	}

	function canRetryCheck() {
		return state.kind === "checking" || state.kind === "connected" || state.kind === "notice";
	}

	async function checkConnection() {
		if (check !== undefined || !canRetryCheck()) {
			return;
		}
		const own = {};
		check = own;
		if (checkFailure) {
			status.textContent = "Checking connection…";
		}
		action.disabled = true;
		checkFailure = false;
		try {
			const listed = await session.listWorkspaces();
			if (check === own && state.kind === "connected" && listed) {
				workspaces = listed;
				showWorkspaces(listed);
			}
		} catch (error) {
			if (
				check === own &&
				canRetryCheck() &&
				!(error instanceof DOMException && error.name === "AbortError")
			) {
				checkFailure = true;
			}
		} finally {
			if (check === own) {
				check = undefined;
				render();
			}
		}
	}

	async function restore() {
		restoreFailed = false;
		action.disabled = true;
		status.textContent = "Checking connection…";
		try {
			await session.restore();
		} catch {
			restoreFailed = true;
			render();
			return;
		}
		await checkConnection();
	}

	async function logout() {
		checkFailure = false;
		try {
			await session.logout();
		} catch {
			if (state.kind === "connected" && workspaces) {
				showWorkspaces(workspaces);
			} else if (state.kind !== "notice") {
				await checkConnection();
			}
			status.textContent = "We could not sign out. Try again.";
		}
	}

	async function act() {
		if (restoreFailed) {
			await restore();
			return;
		}
		if (checkFailure) {
			await checkConnection();
			return;
		}
		switch (state.kind) {
			case "connected": {
				await logout();
				break;
			}
			case "approval": {
				session.cancelPairing();
				break;
			}
			case "disconnected":
			case "reconnect": {
				try {
					await session.connect();
					await checkConnection();
				} catch (error) {
					status.textContent =
						error instanceof PairingExpiredError
							? "This pairing request ended. Start a new connection."
							: "We could not connect to Hephaestus. Try again.";
				}
				break;
			}
			case "notice": {
				await checkConnection();
				break;
			}
			case "connecting":
			case "checking":
			case "signing-out": {
				break;
			}
		}
	}

	action.addEventListener("click", () => {
		void act();
	});
	signOut.addEventListener("click", () => {
		void logout();
	});
	link.addEventListener("click", (event) => {
		event.preventDefault();
		if (state.kind === "approval") {
			post({ type: "open-pairing", pairingId: state.pairingId });
		} else if (state.kind === "notice") {
			post({ type: "open-notice" });
		}
	});
	void restore();
	return { session, reloadWorkspaces: checkConnection };
}
