import { Link } from "@tanstack/react-router";

import { Button, buttonVariants } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Spinner } from "@/components/ui/spinner";
import { Mark as GitHubMark } from "@/integrations/github/components/Mark";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

export type GitHubInstallationSetupState =
	/** Signed in, with GitHub's code: Continue asks Hephaestus to confirm the installation with GitHub. */
	| { status: "confirm"; onConfirm: () => void }
	/** The check runs; nothing more can be sent until it answers. */
	| { status: "pending" }
	/** GitHub's code works once, so a failed check cannot be repeated with it. */
	| { status: "error"; message: string }
	/** An instance admin must adopt the installation. */
	| { status: "awaiting-approval"; canApprove: boolean }
	/** An instance admin declined the installation; one can still adopt it. */
	| { status: "declined"; canApprove: boolean }
	/** The installation has a workspace that the reader is not a member of. */
	| { status: "ready-elsewhere" }
	/** The installation gets its workspace without an admin, at the latest after an open connect attempt ends. */
	| { status: "setting-up" }
	/** The workspace of the installation's organization is being deleted. Until that ends, nobody can adopt it. */
	| { status: "waiting-for-deletion" }
	| { status: "signed-out"; requiresApproval: boolean; onSignIn: () => void }
	| { status: "invalid" };

function copyOf(state: GitHubInstallationSetupState): { title: string; description: string } {
	switch (state.status) {
		case "confirm":
		case "pending": {
			return {
				title: "Finish installing the GitHub App",
				description: "Hephaestus checks with GitHub that you installed the app on this account.",
			};
		}
		case "error": {
			return {
				title: "We could not confirm the installation",
				description: "To try again, install the app again from GitHub.",
			};
		}
		case "awaiting-approval": {
			return {
				title: "Waiting for approval",
				description:
					"An instance administrator must approve this installation before Hephaestus can use it.",
			};
		}
		case "declined": {
			return {
				title: "Installation declined",
				description:
					"An instance administrator declined this installation, so Hephaestus does not use it. Ask an instance administrator if you need it.",
			};
		}
		case "ready-elsewhere": {
			return {
				title: "This installation already has a workspace",
				description:
					"To join it, ask the person who installed the app on GitHub, or an instance administrator.",
			};
		}
		case "setting-up": {
			return {
				title: "Setting up your workspace",
				description:
					"Hephaestus sets up the workspace for this installation. You do not need to do anything. It usually appears in your sidebar shortly. While someone connects GitHub to a workspace, it can take about 20 minutes.",
			};
		}
		case "waiting-for-deletion": {
			return {
				title: "Waiting for a deletion",
				description:
					"The workspace of this organization is being deleted. After that, Hephaestus sets up a new workspace, or asks an instance administrator to approve it first. You do not need to do anything.",
			};
		}
		case "signed-out": {
			// Which of the two applies to this installation is known only after the sign-in.
			return {
				title: "Sign in to see your workspace",
				description: state.requiresApproval
					? "An instance administrator must approve a new installation before Hephaestus can use it. If the GitHub account already has a workspace, this is usually not necessary."
					: "Hephaestus sets up the workspace for this installation.",
			};
		}
		case "invalid": {
			return {
				title: "This link is incomplete",
				description:
					"GitHub did not send the confirmation that Hephaestus needs. Install the app again from GitHub.",
			};
		}
	}
}

/** Where GitHub sends a person after they install the GitHub App on an account. */
export function GitHubInstallationSetupPage({ state }: { state: GitHubInstallationSetupState }) {
	const showSpinner = usePendingSpinner(state.status === "pending");
	const { title, description } = copyOf(state);

	return (
		<div className="mx-auto flex min-h-svh w-full max-w-lg items-center p-4">
			<Card className="w-full">
				<CardHeader>
					<CardTitle>
						<h1 className="flex items-center gap-2">
							<GitHubMark aria-hidden size={20} className="shrink-0" />
							{title}
						</h1>
					</CardTitle>
					<CardDescription aria-live="polite" aria-atomic="true">
						{description}
					</CardDescription>
				</CardHeader>
				{state.status === "error" && (
					<CardContent>
						<p role="alert" className="text-sm text-destructive">
							{state.message}
						</p>
					</CardContent>
				)}
				<CardFooter className="gap-2">
					{state.status === "confirm" && <Button onClick={state.onConfirm}>Continue</Button>}
					{state.status === "pending" && (
						// A status, not an action: nothing to press while the check runs.
						<p className="flex items-center gap-2 text-sm text-muted-foreground">
							{showSpinner && <Spinner />}
							Checking…
						</p>
					)}
					{(state.status === "awaiting-approval" || state.status === "declined") &&
						state.canApprove && (
							<Link to="/admin/github-installations" className={buttonVariants()}>
								Review installations
							</Link>
						)}
					{state.status === "signed-out" && <Button onClick={state.onSignIn}>Sign in</Button>}
					{state.status !== "confirm" &&
						state.status !== "pending" &&
						state.status !== "signed-out" && (
							<Link to="/" className={buttonVariants({ variant: "outline" })}>
								Go to Hephaestus
							</Link>
						)}
				</CardFooter>
			</Card>
		</div>
	);
}
