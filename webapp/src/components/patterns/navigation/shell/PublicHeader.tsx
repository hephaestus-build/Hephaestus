import { Link } from "@tanstack/react-router";

import { cn } from "cn";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";
import { Button } from "@/components/ui/button";
import { FOCUS_RING } from "@/components/ui/focus";
import type { Session } from "@/runtime/auth/AuthContext";

export interface PublicHeaderProps {
	/** An unchecked session can open the workspace through the login route. */
	session: Exclude<Session, "signed-in">;
	sessionRetryPending: boolean;
	onSignIn: () => void;
	/** Reads the session again when the server could not answer. */
	onRetrySession: () => void;
}

/** The top of a page for a reader who is not signed in, who has no sidebar. */
export function PublicHeader({
	session,
	sessionRetryPending,
	onSignIn,
	onRetrySession,
}: PublicHeaderProps) {
	return (
		<header className={PAGE_GUTTERS}>
			<div className="mx-auto flex h-16 max-w-6xl items-center gap-2">
				<Link
					to="/"
					preload={session === "unchecked" ? false : undefined}
					aria-label="Hephaestus home"
					className={cn("flex rounded-md", FOCUS_RING)}
				>
					<HephaestusLogo
						className="gap-2.5"
						markClassName="size-8"
						wordmarkClassName="text-lg max-[359px]:sr-only"
					/>
				</Link>
				<div className="ms-auto flex items-center gap-2">
					{session === "unchecked" && (
						<Button variant="outline" render={<Link to="/login" preload={false} />}>
							Open your workspace
						</Button>
					)}
					{(session === "signed-out" || session === "loading") && (
						<Button variant="outline" onClick={onSignIn} disabled={session === "loading"}>
							Sign in
						</Button>
					)}
					{/* Mounted before its text, so that screen readers announce the change. */}
					<p
						aria-live="polite"
						className="text-xs leading-tight text-muted-foreground empty:sr-only max-sm:max-w-16 sm:text-sm"
					>
						{session === "unavailable" ? (
							<>
								{/* A phone has room for the short form; only the shown one is read out. */}
								<span className="sm:hidden">Not reachable</span>
								<span className="max-sm:hidden">Hephaestus is not reachable right now</span>
							</>
						) : null}
					</p>
					{session === "unavailable" && (
						<Button
							variant="outline"
							size="sm"
							pending={sessionRetryPending}
							onClick={onRetrySession}
						>
							{sessionRetryPending ? "Reconnecting…" : "Reconnect"}
						</Button>
					)}
				</div>
			</div>
		</header>
	);
}
