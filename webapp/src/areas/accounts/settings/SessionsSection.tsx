import { BotIcon, MonitorIcon, PaletteIcon, PuzzleIcon } from "lucide-react";
import { type ReactNode, useId, useRef } from "react";
import { Section } from "@/components/patterns/page/Section";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

import type { SessionView } from "@/api/types.gen";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	ItemGroup,
	ItemMedia,
	ItemDescription,
	Item,
	ItemTitle,
	ItemActions,
	ItemContent,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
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

export interface SessionsSectionProps {
	state: SessionsState;
}

export function SessionsSection({ state }: SessionsSectionProps) {
	const headingRef = useRef<HTMLHeadingElement>(null);
	const sectionId = useId();
	const keepFocusInSessions = useFocusOnLeave(`${sectionId}-title`);
	const today = new Date(useNow());
	const sessions = state.status === "ready" ? state.sessions : [];
	const otherSessionCount = sessions.filter((s) => !s.current).length;

	let body: ReactNode;
	if (state.status === "loading") {
		body = (
			<ItemGroup variant="outline" aria-busy="true" aria-label="Loading sessions…">
				{Array.from({ length: 2 }, (_, index) => (
					<Item key={index} role="listitem" variant="row">
						<ItemMedia variant="icon">
							<Skeleton className="size-4" />
						</ItemMedia>
						<ItemContent>
							<Skeleton className="h-4 w-40 max-w-full" />
							<Skeleton className="h-4 w-72 max-w-full" />
						</ItemContent>
						<ItemActions>
							<Skeleton className="h-8 w-20" />
						</ItemActions>
					</Item>
				))}
			</ItemGroup>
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
			<ItemGroup variant="outline">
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
						<Item key={session.sessionId} role="listitem" aria-label={name} variant="row">
							<ItemMedia variant="icon">
								<SessionIcon aria-hidden />
							</ItemMedia>
							<ItemContent>
								<ItemTitle>
									<span title={session.userAgent ?? undefined}>{label}</span>
									{session.current && <Badge variant="secondary">This device</Badge>}
								</ItemTitle>
								{selfName !== undefined && (
									<ItemDescription data-agent-hidden>
										This editor calls itself ‘<bdi>{selfName}</bdi>’
									</ItemDescription>
								)}
								{scopes !== undefined && <ItemDescription>{scopes}</ItemDescription>}
								<ItemDescription>
									{[session.ip, signedIn, expiresAt && `expires ${formatDayTime(expiresAt, today)}`]
										.filter(Boolean)
										.join(" · ") || "No session details available"}
								</ItemDescription>
							</ItemContent>
							{!session.current && (
								<ItemActions>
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
								</ItemActions>
							)}
						</Item>
					);
				})}
			</ItemGroup>
		);
	}

	const refreshError = state.status === "ready" ? state.refreshError : undefined;
	return (
		<Section
			id={sectionId}
			size="lg"
			title="Active sessions"
			headingRef={headingRef}
			description="Sign out of browsers and devices you no longer use."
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
									className="shrink-0"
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
		>
			{refreshError && (
				<QueryErrorAlert
					error={refreshError.error}
					title="We could not refresh your sessions"
					pending={refreshError.pending}
					onRetry={refreshError.onRetry}
				/>
			)}
			{body}
		</Section>
	);
}
