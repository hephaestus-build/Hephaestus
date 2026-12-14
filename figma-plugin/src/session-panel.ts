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
		// oxlint-disable-next-line promise/avoid-new -- Adapt the matching Figma bridge reply to a promise.
		const reply = await new Promise<StorageReply>((resolve) => {
			requests.set(id, resolve);
			post({ id, ...command });
		});
		return reply;
	}

	return {
		async read() {
			const reply = await ask({ type: "session-load" });
			if (reply.type !== "session-loaded") {
				throw new Error("Figma could not load the connection.");
			}
			return reply.session;
		},
		async owns(pairingId, revision) {
			const reply = await ask({ type: "session-check", pairingId, revision });
			if (reply.type !== "session-checked") {
				throw new Error("Figma could not check the connection.");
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

async function wait(delay: number, signal: AbortSignal): Promise<void> {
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
	status: HTMLParagraphElement;
	action: HTMLButtonElement;
	link: HTMLAnchorElement;
}

export function mountSession({ status, action, link }: SessionControls) {
	let state: SessionState = { kind: "disconnected" };
	const session = createHostSession({
		origin: HEPHAESTUS_ORIGIN,
		fetch: globalThis.fetch,
		store: panelStore(),
		crypto: globalThis.crypto,
		now: Date.now,
		wait,
		onState: render,
	});
	let restoreFailed = false;
	let connectionCheckFailed = false;
	let checkingConnection = false;

	function render(next: SessionState) {
		const previous = state;
		state = next;
		action.hidden = false;
		action.disabled = false;
		link.hidden = true;
		switch (state.kind) {
			case "disconnected": {
				status.textContent = "";
				action.textContent = "Connect to Hephaestus";
				break;
			}
			case "reconnect": {
				status.textContent = "Your connection ended. Reconnect to keep using Hephaestus.";
				action.textContent = "Reconnect";
				break;
			}
			case "connecting": {
				status.textContent = "Connecting…";
				action.hidden = true;
				break;
			}
			case "approval": {
				status.textContent = `Choose ${formatUserCode(state.userCode)} in Hephaestus.`;
				link.href = pairingLink(HEPHAESTUS_ORIGIN, state.pairingId);
				link.textContent = "Open pairing request";
				link.hidden = false;
				action.textContent = "Cancel connection";
				if (previous.kind === "connecting") {
					post({ type: "open-pairing", pairingId: state.pairingId });
				}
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
				action.disabled = checkingConnection;
				break;
			}
			case "signing-out": {
				status.textContent = "Signing out…";
				action.hidden = true;
				break;
			}
		}
	}

	async function checkConnection() {
		if (checkingConnection) {
			return;
		}
		checkingConnection = true;
		if (state.kind === "notice") {
			action.disabled = true;
		}
		if (connectionCheckFailed) {
			status.textContent = "Checking connection…";
		}
		connectionCheckFailed = false;
		try {
			await session.listTeams();
			if (state.kind === "connected") {
				render(state);
			}
		} catch (error) {
			if (error instanceof DOMException && error.name === "AbortError") {
				return;
			}
			connectionCheckFailed = true;
			status.textContent = "We could not check your connection. Return to this panel to try again.";
		} finally {
			checkingConnection = false;
			if (state.kind === "notice") {
				render(state);
			}
		}
	}

	async function restore() {
		action.disabled = true;
		status.textContent = "Checking connection…";
		try {
			await session.restore();
			restoreFailed = false;
		} catch {
			restoreFailed = true;
			status.textContent = "We could not read your connection from Figma.";
			action.textContent = "Try again";
			action.hidden = false;
			action.disabled = false;
			return;
		}
		await checkConnection();
	}

	async function act() {
		if (restoreFailed) {
			await restore();
			return;
		}
		switch (state.kind) {
			case "connected": {
				try {
					await session.logout();
				} catch {
					status.textContent = "We could not sign out. Try again.";
				}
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
			case "signing-out": {
				break;
			}
		}
	}

	action.addEventListener("click", () => {
		void act();
	});
	link.addEventListener("click", (event) => {
		event.preventDefault();
		if (state.kind === "approval") {
			post({ type: "open-pairing", pairingId: state.pairingId });
		} else if (state.kind === "notice") {
			post({ type: "open-notice" });
		}
	});
	function onReturn() {
		if (state.kind === "connected" && connectionCheckFailed) {
			void checkConnection();
		}
	}
	window.addEventListener("focus", onReturn);
	document.addEventListener("visibilitychange", () => {
		if (document.visibilityState === "visible") {
			onReturn();
		}
	});
	void restore();
}
