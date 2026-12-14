import { sha256 } from "./sha256.ts";

function base64Url(bytes: Uint8Array): string {
	let binary = "";
	for (const byte of bytes) {
		binary += String.fromCodePoint(byte);
	}
	return btoa(binary).replaceAll("+", "-").replaceAll("/", "_").replace(/[=]+$/u, "");
}

export function createCodePair(crypto: Pick<Crypto, "getRandomValues"> | undefined) {
	if (typeof crypto?.getRandomValues !== "function") {
		throw new Error("Web Crypto is unavailable.");
	}
	const verifier = base64Url(crypto.getRandomValues(new Uint8Array(32)));
	// The panel has a null origin, so Web Crypto supplies the random bytes but not crypto.subtle.
	const challenge = base64Url(sha256(new TextEncoder().encode(verifier)));
	return { verifier, challenge };
}

export const POLL_INTERVAL_MS = 5000;

export function formatUserCode(code: string): string {
	return `${code.slice(0, 4)}-${code.slice(4)}`;
}

export function pairingShouldWait(status: number | undefined, problem: unknown): boolean {
	if (status !== 409 || typeof problem !== "object" || problem === null || !("type" in problem)) {
		return false;
	}
	const type = typeof problem.type === "string" ? problem.type.split("#").at(-1) : undefined;
	return type === "pairing-pending" || type === "concurrent-modification";
}

export function retryDelay(header: string | null, now: number): number {
	const value = header?.trim() ?? "";
	const delay = /^\d+$/u.test(value) ? Number(value) * 1000 : Date.parse(value) - now;
	return Number.isFinite(delay) ? Math.max(0, delay) : POLL_INTERVAL_MS;
}

export const isPairingId = (value: unknown): value is string =>
	typeof value === "string" && /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/iu.test(value);

export function pairingLink(origin: string, pairingId: string): string {
	return `${origin}/pair?request=${encodeURIComponent(pairingId)}`;
}
