import { MonitorIcon, PaletteIcon, PuzzleIcon } from "lucide-react";
import { useRef } from "react";

import { AgentIcon } from "@/components/icons/concept-icons";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import type { SessionView } from "@/api/types.gen";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { installedClientName } from "@/domain/accounts/login";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import { asDate, formatDate, formatDayTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { hasText } from "@/lib/text";

import {
	SettingsEmpty,
	SettingsGroup,
	SettingsRow,
} from "@/modules/platform/navigation/shared/SettingsGroup";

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
	if (session.client === "WEB") {
		return describeUserAgent(session.userAgent);
	}
	const client = installedClientName(session.client);
	return session.client === "BROWSER_EXTENSION"
		? `${client} in ${describeUserAgent(session.userAgent)}`
		: client;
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
	MCP_CLIENT: AgentIcon,
	FIGMA_PLUGIN: PaletteIcon,
} satisfies Record<SessionView["client"], unknown>;

/** What an editor session may do, in the words of the row. The server fixes the list by kind. */
const SCOPE_TEXT: Record<string, string> = {
	"host:submit": "submit work",
	"host:feedback:read": "read feedback",
};

function describeScopes(scopes: string[]): string | undefined {
	return scopes.length === 0
		? undefined
		: `Can ${scopes.map((scope) => SCOPE_TEXT[scope] ?? scope).join(", ")}`;
}

interface ReadFailure {
	error: unknown;
	pending: boolean;
	onRetry: () => void;
}

export type SessionsState =
	| { status: "loading" }
	| ({ status: "error" } & ReadFailure)
	| {
			status: "ready";
			sessions: SessionView[];
			/** The sessions being revoked: each shows a spinner and blocks a repeat click. */
			revokingSessionIds: ReadonlySet<string>;
			revokingOthers: boolean;
			onRevoke: (sessionId: string) => void;
			onRevokeOthers: () => void;
			/** A later read failed: the list above is the last one that loaded. */
			refreshError?: ReadFailure;
	  };

export interface SessionsSectionProps {
	state: SessionsState;
}

export function SessionsSection({ state }: SessionsSectionProps) {
	const headingRef = useRef<HTMLHeadingElement>(null);
	const keepFocusInSessions = useFocusOnLeave(headingRef);
	const today = new Date(useNow());
	const sessions = state.status === "ready" ? state.sessions : [];
	const otherSessionCount = sessions.filter((s) => !s.current).length;

	const rows = rowLabels(sessions, today);
	let failure: ReadFailure | undefined;
	if (state.status === "error") {
		failure = state;
	} else if (state.status === "ready") {
		failure = state.refreshError;
	}
	return (
		<SettingsGroup
			id="sessions"
			title={SETTINGS.sessions.label}
			headingRef={headingRef}
			list={state.status === "loading" ? "Loading sessions…" : sessions.length > 0}
			aria-busy={state.status === "loading"}
			actions={
				state.status === "ready" && otherSessionCount > 0 ? (
					<AlertDialog>
						<AlertDialogTrigger
							render={
								<Button
									ref={keepFocusInSessions}
									pending={state.revokingOthers}
									variant="outline"
									size="sm"
									data-agent-hidden
								>
									{state.revokingOthers
										? "Signing out…"
										: `Sign out ${otherSessionCount} other ${otherSessionCount === 1 ? "session" : "sessions"}`}
								</Button>
							}
						/>
						<ConfirmDialogContent
							title={`Sign out of ${otherSessionCount} other ${otherSessionCount === 1 ? "session" : "sessions"}?`}
							description="You’ll stay signed in here. You’ll need to sign in again everywhere else."
							confirmVariant="default"
							confirmLabel="Sign out other sessions"
							onConfirm={state.onRevokeOthers}
						/>
					</AlertDialog>
				) : undefined
			}
			notice={
				failure && (
					<QueryErrorAlert
						error={failure.error}
						title={
							state.status === "error"
								? "We could not load your sessions"
								: "We could not refresh your sessions"
						}
						pending={failure.pending}
						onRetry={failure.onRetry}
					/>
				)
			}
		>
			{state.status === "loading" &&
				Array.from({ length: 2 }, (_, index) => (
					<SettingsRow
						key={index}
						role="listitem"
						media={<Skeleton className="size-4" />}
						label={<Skeleton className="h-4 w-40 max-w-full" />}
						description={<Skeleton className="h-4 w-72 max-w-full" />}
					>
						<Skeleton className="h-8 w-20" />
					</SettingsRow>
				))}
			{state.status === "ready" && sessions.length === 0 && (
				<SettingsEmpty>No active sessions found.</SettingsEmpty>
			)}
			{state.status === "ready" &&
				sessions.map((session, index) => {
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
						<SettingsRow
							key={session.sessionId}
							role="listitem"
							aria-label={name}
							media={<SessionIcon aria-hidden />}
							label={<span title={session.userAgent ?? undefined}>{label}</span>}
							badge={session.current && <Badge variant="secondary">This device</Badge>}
							description={
								<>
									{selfName !== undefined && (
										<p data-agent-hidden>
											This editor calls itself ‘<bdi>{selfName}</bdi>’
										</p>
									)}
									{scopes !== undefined && <p>{scopes}</p>}
									<p>
										{[session.ip, signedIn, expiresAt && `expires ${formatDate(expiresAt)}`]
											.filter(Boolean)
											.join(" · ") || "No session details available"}
									</p>
								</>
							}
						>
							{!session.current && (
								<Button
									ref={keepFocusInSessions}
									pending={isRevokingThis}
									variant="outline"
									size="sm"
									// Room for the spinner, so that the text beside it keeps its line breaks.
									className="min-w-24"
									disabled={!hasText(session.sessionId)}
									onClick={() => {
										if (hasText(session.sessionId)) {
											state.onRevoke(session.sessionId);
										}
									}}
									aria-label={`Sign out ${name}`}
									data-agent-hidden
								>
									Sign out
								</Button>
							)}
						</SettingsRow>
					);
				})}
		</SettingsGroup>
	);
}
