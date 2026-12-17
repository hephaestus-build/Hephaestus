import { BotIcon, MonitorIcon, PaletteIcon, PuzzleIcon } from "lucide-react";
import { type ReactNode, useRef } from "react";

import type { SessionView } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useNow } from "@/components/common/use-now";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
	AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate, formatDayTime } from "@/lib/dates";
import { hasText } from "@/lib/text";

const OS_TOKENS: readonly (readonly [RegExp, string])[] = [
	[/Windows/u, "Windows"],
	[/iPhone|iPad|iPod/u, "iOS"],
	[/Mac OS X|Macintosh/u, "macOS"],
	[/Android/u, "Android"],
	[/CrOS/u, "ChromeOS"],
	[/Linux/u, "Linux"],
];

const BROWSER_TOKENS: readonly (readonly [RegExp, string])[] = [
	[/Edg\//u, "Edge"],
	[/OPR\/|Opera/u, "Opera"],
	[/Firefox\//u, "Firefox"],
	[/Chrome\//u, "Chrome"],
	[/Safari\//u, "Safari"],
];

function firstMatch(tokens: readonly (readonly [RegExp, string])[], ua: string) {
	return tokens.find(([pattern]) => pattern.test(ua))?.[1];
}

/**
 * Best-effort "Browser on OS" label from a raw User-Agent string. A raw UA is unreadable to humans,
 * so a user can't tell their sessions apart — the recognition the revoke feature depends on. The raw
 * string is kept as a tooltip for the rare case the heuristic misses. Order matters (Edge/Opera
 * before Chrome; Chrome before Safari) because UAs nest these tokens.
 */
function describeUserAgent(ua?: string): string {
	if (!hasText(ua)) {
		return "Unknown device";
	}
	const os = firstMatch(OS_TOKENS, ua);
	const browser = firstMatch(BROWSER_TOKENS, ua);
	if (browser !== undefined && os !== undefined) {
		return `${browser} on ${os}`;
	}
	if (browser !== undefined) {
		return browser;
	}
	if (os !== undefined) {
		return os;
	}
	return ua;
}

/**
 * The label a person recognises a session by. A browser extension signs in on its own, beside the
 * browser tab it lives in, so its row says so rather than repeating that browser's label. An MCP
 * client's user agent is an HTTP library, so its row names the kind of client instead. An editor's row
 * names the product.
 */
function describeSession(session: SessionView): string {
	if (session.client === "MCP_CLIENT") {
		return "MCP client";
	}
	if (session.client === "FIGMA_PLUGIN") {
		return "Figma plugin";
	}
	const device = describeUserAgent(session.userAgent);
	return session.client === "BROWSER_EXTENSION" ? `Browser extension in ${device}` : device;
}

/** How many of `names` equal `name`, and the place of the one at `index` among them. */
function placeOf(names: readonly string[], index: number) {
	const name = names[index];
	return {
		count: names.filter((other) => other === name).length,
		place: names.slice(0, index + 1).filter((other) => other === name).length,
	};
}

/**
 * What tells each row and its Sign out apart, for the eye and for a screen reader. Two sessions can share a label,
 * such as two Figma plugins: the time that their rows show comes first, then their place in the list when the time
 * is the same too. The label that an editor wrote is never part of it.
 */
function rowLabels(sessions: readonly SessionView[], today: Date) {
	const labels = sessions.map(describeSession);
	const timed = labels.map((label, index) => {
		const issuedAt = asDate(sessions[index]?.issuedAt);
		return placeOf(labels, index).count > 1 && issuedAt
			? `${label}, signed in ${formatDayTime(issuedAt, today)}`
			: label;
	});
	return labels.map((label, index) => {
		const { count, place } = placeOf(timed, index);
		const suffix = count > 1 ? ` (${place} of ${count})` : "";
		return { visible: `${label}${suffix}`, name: `${timed[index] ?? label}${suffix}` };
	});
}

const SESSION_ICONS = {
	WEB: MonitorIcon,
	BROWSER_EXTENSION: PuzzleIcon,
	MCP_CLIENT: BotIcon,
	FIGMA_PLUGIN: PaletteIcon,
} satisfies Record<SessionView["client"], unknown>;

/** What an editor session may do, in the words of the row. The server fixes the list by kind. */
const SCOPE_TEXT: Record<string, string> = {
	"host:submit": "submit work",
	"host:feedback:read": "read feedback",
	"host:mentor:converse": "talk with the mentor",
};

function describeScopes(scopes: string[]): string | undefined {
	return scopes.length === 0
		? undefined
		: `Can ${scopes.map((scope) => SCOPE_TEXT[scope] ?? scope).join(", ")}`;
}

export type SessionsState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			sessions: SessionView[];
			/** The sessions being revoked: each shows a spinner and blocks a repeat click. */
			revokingSessionIds: ReadonlySet<string>;
			revokingOthers: boolean;
			onRevoke: (sessionId: string) => void;
			onRevokeOthers: () => void;
			/** A later read failed: the list above is the last one that loaded. */
			refreshError?: { error: unknown; pending: boolean; onRetry: () => void };
	  };

const HEADING_ID = "sessions-heading";

/**
 * Gives focus to the section's heading when a Sign out that has it leaves with its session, instead
 * of to the page. React detaches a ref before it removes the element, so the button still has focus
 * here. Declared outside the component, so the cleanup runs only when the button goes.
 */
function keepFocusInSessions(button: HTMLButtonElement | null) {
	return () => {
		if (button !== null && button === document.activeElement) {
			document.getElementById(HEADING_ID)?.focus();
		}
	};
}

export interface SessionsSectionProps {
	state: SessionsState;
}

export function SessionsSection({ state }: SessionsSectionProps) {
	const othersTrigger = useRef<HTMLButtonElement>(null);
	const today = new Date(useNow());
	const sessions = state.status === "ready" ? state.sessions : [];
	const otherSessionCount = sessions.filter((s) => !s.current).length;

	let body: ReactNode;
	if (state.status === "loading") {
		body = (
			<div className="space-y-3" role="list" aria-busy="true" aria-label="Loading sessions…">
				{Array.from({ length: 2 }, (_, index) => (
					<div
						key={index}
						role="listitem"
						className="flex items-center justify-between gap-4 rounded-lg border p-4"
					>
						<div className="flex min-w-0 items-center gap-3">
							<Skeleton className="size-5 shrink-0" />
							<div className="space-y-1.5">
								<Skeleton className="h-4 w-40" />
								<Skeleton className="h-3 w-56" />
							</div>
						</div>
						<Skeleton className="h-7 w-16" />
					</div>
				))}
			</div>
		);
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load your sessions"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (sessions.length === 0) {
		body = <p className="text-sm text-muted-foreground">No active sessions found.</p>;
	} else {
		const rows = rowLabels(sessions, today);
		body = (
			<div className="space-y-3" role="list">
				{sessions.map((session, index) => {
					const issuedAt = asDate(session.issuedAt);
					const expiresAt = asDate(session.expiresAt);
					const signedIn = issuedAt && `signed in ${formatDayTime(issuedAt, today)}`;
					const label = rows[index]?.visible ?? describeSession(session);
					const name = rows[index]?.name ?? label;
					// The editor wrote this text, so the row quotes it as a claim. It stays out of every accessible name,
					// which an agent's page tools read beside the Sign out button.
					const selfName = hasText(session.deviceLabel) ? session.deviceLabel : undefined;
					const scopes = describeScopes(session.scopes);
					const SessionIcon = SESSION_ICONS[session.client];
					const isRevokingThis =
						hasText(session.sessionId) && state.revokingSessionIds.has(session.sessionId);
					return (
						<div
							key={session.sessionId}
							role="listitem"
							aria-label={name}
							className="flex items-center justify-between gap-4 rounded-lg border p-4"
						>
							<div className="flex min-w-0 items-center gap-3">
								<SessionIcon className="size-5 shrink-0" aria-hidden="true" />
								<div className="min-w-0">
									<div className="flex items-center gap-2">
										<span
											className="truncate text-sm font-medium"
											title={session.userAgent ?? undefined}
										>
											{label}
										</span>
										{session.current && <Badge variant="secondary">This device</Badge>}
									</div>
									{/* These two lines wrap: a cut label or permission would mislead. */}
									{selfName !== undefined && (
										<p data-agent-hidden className="text-xs wrap-anywhere text-muted-foreground">
											This editor calls itself ‘<bdi>{selfName}</bdi>’
										</p>
									)}
									{scopes !== undefined && (
										<p className="text-xs text-muted-foreground">{scopes}</p>
									)}
									<p className="truncate text-xs text-muted-foreground">
										{[
											session.ip,
											signedIn,
											expiresAt && `expires ${formatDayTime(expiresAt, today)}`,
										]
											.filter(Boolean)
											.join(" · ") || "No session details available"}
									</p>
								</div>
							</div>

							{session.current ? (
								<Button variant="outline" size="sm" disabled aria-label="Current session">
									Current
								</Button>
							) : (
								<Button
									ref={keepFocusInSessions}
									pending={isRevokingThis}
									variant="outline"
									size="sm"
									disabled={!hasText(session.sessionId)}
									onClick={() => {
										if (hasText(session.sessionId)) {
											state.onRevoke(session.sessionId);
										}
									}}
									aria-label={isRevokingThis ? `Signing out ${name}` : `Sign out ${name}`}
									data-agent-hidden
								>
									{isRevokingThis ? "Signing out…" : "Sign out"}
								</Button>
							)}
						</div>
					);
				})}
			</div>
		);
	}

	const refreshError = state.status === "ready" ? state.refreshError : undefined;
	return (
		<section className="space-y-4" aria-labelledby={HEADING_ID}>
			<div className="flex items-start justify-between gap-4">
				<div className="space-y-1">
					{/* Takes focus when the control that had it leaves with its session. */}
					<h2 id={HEADING_ID} tabIndex={-1} className="text-xl font-semibold">
						Active sessions
					</h2>
					<p className="text-sm text-muted-foreground">
						Devices and browsers currently signed in to your account.
					</p>
				</div>
				{state.status === "ready" && otherSessionCount > 0 && (
					<AlertDialog>
						<AlertDialogTrigger
							render={
								<Button
									ref={othersTrigger}
									pending={state.revokingOthers}
									variant="outline"
									size="sm"
									className="mt-1 shrink-0"
									data-agent-hidden
								>
									{state.revokingOthers ? (
										"Signing out…"
									) : (
										<>
											Sign out {otherSessionCount} other{" "}
											{otherSessionCount === 1 ? "session" : "sessions"}
										</>
									)}
								</Button>
							}
						/>
						{/* Once the other sessions end, this dialog and its trigger leave together. */}
						<AlertDialogContent
							finalFocus={() =>
								othersTrigger.current?.isConnected === true
									? othersTrigger.current
									: document.getElementById(HEADING_ID)
							}
						>
							<AlertDialogHeader>
								<AlertDialogTitle>
									Sign out of {otherSessionCount} other{" "}
									{otherSessionCount === 1 ? "session" : "sessions"}?
								</AlertDialogTitle>
								<AlertDialogDescription>
									This ends every session except the one you are using now. The other{" "}
									{otherSessionCount === 1 ? "device" : `${otherSessionCount} devices`} will need to
									sign in again.
								</AlertDialogDescription>
							</AlertDialogHeader>
							<AlertDialogFooter>
								<AlertDialogCancel>Cancel</AlertDialogCancel>
								<AlertDialogAction onClick={state.onRevokeOthers} pending={state.revokingOthers}>
									Sign out other sessions
								</AlertDialogAction>
							</AlertDialogFooter>
						</AlertDialogContent>
					</AlertDialog>
				)}
			</div>

			{refreshError && (
				<QueryErrorAlert
					error={refreshError.error}
					title="We could not refresh your sessions"
					pending={refreshError.pending}
					onRetry={refreshError.onRetry}
				/>
			)}
			{body}
		</section>
	);
}
