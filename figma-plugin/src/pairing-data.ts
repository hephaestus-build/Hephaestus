export type HostKind = "FIGJAM" | "FIGMA_DESIGN";

export interface PairingRequest {
	pairingId: string;
	userCode: string;
	expiresAt: string;
}

export type PendingPairing = PairingRequest & { verifier: string };

export interface Connection {
	grant: string;
	expiresAt: string;
	account: { name: string };
	team: { id: string; name: string };
	workspace: { slug: string; name: string };
}

export type HostResult<T> =
	| { kind: "OK"; data: T }
	| { kind: "PROBLEM"; status: number; type: string | undefined; retryAfter: string | null };

export function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function isPairingId(value: unknown): value is string {
	return typeof value === "string" && /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/iu.test(value);
}

function instant(value: unknown): value is string {
	return typeof value === "string" && value.length <= 35 && Number.isFinite(Date.parse(value));
}

function text(value: unknown, max = 256): value is string {
	return typeof value === "string" && value.length > 0 && value.length <= max;
}

export function readPairing(value: unknown): PairingRequest | undefined {
	if (!isRecord(value)) {
		return undefined;
	}
	const { pairingId, userCode, expiresAt } = value;
	if (
		isPairingId(pairingId) &&
		typeof userCode === "string" &&
		/^[A-Z0-9]{8}$/u.test(userCode) &&
		instant(expiresAt)
	) {
		return { pairingId, userCode, expiresAt };
	}
	return undefined;
}

export function readConnection(value: unknown): Connection | undefined {
	if (!isRecord(value)) {
		return undefined;
	}
	const { grant, expiresAt, account, team, workspace } = value;
	if (
		!text(grant, 1024) ||
		!/^[\w.~+/-]+=*$/u.test(grant) ||
		!instant(expiresAt) ||
		!isRecord(account) ||
		!text(account.name) ||
		!isRecord(team) ||
		!isPairingId(team.id) ||
		!text(team.name) ||
		!isRecord(workspace) ||
		!text(workspace.slug) ||
		!text(workspace.name)
	) {
		return undefined;
	}
	return {
		grant,
		expiresAt,
		account: { name: account.name },
		team: { id: team.id, name: team.name },
		workspace: { slug: workspace.slug, name: workspace.name },
	};
}
