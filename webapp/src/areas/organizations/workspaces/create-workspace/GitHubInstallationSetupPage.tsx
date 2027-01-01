import { Link } from "@tanstack/react-router";
import { OctagonXIcon } from "lucide-react";
import { type SyntheticEvent, useId, useState } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Field, FieldLabel, FieldLegend, FieldSet } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Spinner } from "@/components/ui/spinner";
import { Mark as GitHubMark } from "@/integrations/github/components/Mark";
import type { LoadState } from "@/lib/panel-state";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

/** A workspace that the person administers. */
export interface SetupWorkspace {
	slug: string;
	name: string;
}

export type GitHubInstallationSetupState =
	/** The sign-in or the person's workspaces are on their way. */
	| { status: "loading" }
	/** Signed in, with GitHub's code: the person chooses the workspace that uses the installation. */
	| {
			status: "choose";
			workspaces: SetupWorkspace[];
			connecting: boolean;
			/** Why the server refused the last try. The form stays, because a refusal of the workspace leaves GitHub's code unused. */
			error?: string;
			onConnect: (workspaceSlug: string) => void;
	  }
	/** The person administers no workspace, so there is none to connect. */
	| { status: "no-workspace" }
	/** The person's workspaces could not be read. */
	| Extract<LoadState, { status: "error" }>
	| { status: "signed-out"; onSignIn: () => void }
	/** The address has no installation or no code from GitHub. */
	| { status: "invalid" };

function copyOf(state: GitHubInstallationSetupState): { title: string; description: string } {
	switch (state.status) {
		case "loading":
		case "error":
		case "choose": {
			return {
				title: "Connect GitHub",
				description:
					"Choose the workspace that uses this installation of the GitHub App. You must own the GitHub account where the app is installed.",
			};
		}
		case "no-workspace": {
			return {
				title: "No workspace to connect",
				description:
					"You administer no workspace. Ask a workspace admin to connect GitHub from Integrations, or create a workspace.",
			};
		}
		case "signed-out": {
			return {
				title: "Sign in to connect GitHub",
				description:
					"Sign in with the GitHub account that installed the app. Then choose the workspace that uses this installation.",
			};
		}
		case "invalid": {
			return {
				title: "This link is incomplete",
				description:
					"GitHub did not send the confirmation that Hephaestus needs. To connect GitHub, open Integrations in your workspace.",
			};
		}
	}
}

/** Where GitHub sends a person after they install the GitHub App on an account. */
export function GitHubInstallationSetupPage({ state }: { state: GitHubInstallationSetupState }) {
	const showSpinner = usePendingSpinner(state.status === "loading");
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
				{state.status === "choose" && <WorkspaceChoice {...state} />}
				{state.status === "error" && (
					<CardContent>
						<QueryErrorAlert
							title="Couldn’t load your workspaces"
							error={state.error}
							onRetry={state.onRetry}
							pending={state.pending}
						/>
					</CardContent>
				)}
				{state.status !== "choose" && (
					<CardFooter className="gap-2">
						{state.status === "loading" && (
							// A status, not an action: nothing to press while the workspaces load.
							<p className="flex items-center gap-2 text-sm text-muted-foreground">
								{showSpinner && <Spinner />}
								Loading your workspaces…
							</p>
						)}
						{state.status === "signed-out" && <Button onClick={state.onSignIn}>Sign in</Button>}
						{state.status === "no-workspace" && (
							<Link to="/workspaces/new" className={buttonVariants()}>
								Create workspace
							</Link>
						)}
						{state.status !== "loading" && state.status !== "signed-out" && (
							<Link to="/" className={buttonVariants({ variant: "outline" })}>
								Go to Hephaestus
							</Link>
						)}
					</CardFooter>
				)}
			</Card>
		</div>
	);
}

function WorkspaceChoice({
	workspaces,
	connecting,
	error,
	onConnect,
}: Extract<GitHubInstallationSetupState, { status: "choose" }>) {
	const id = useId();
	const [only] = workspaces;
	// One workspace needs no choice. Among several, the person says which one.
	const [chosen, setChosen] = useState(workspaces.length === 1 ? only?.slug : undefined);

	function handleSubmit(event: SyntheticEvent) {
		event.preventDefault();
		if (chosen !== undefined && !connecting) {
			onConnect(chosen);
		}
	}

	return (
		<form onSubmit={handleSubmit} className="contents">
			<CardContent className="flex flex-col gap-4">
				<FieldSet disabled={connecting}>
					<FieldLegend variant="label">Workspace</FieldLegend>
					<RadioGroup
						// `null` and not `undefined`: the group stays controlled, and Tab reaches the first radio.
						value={chosen ?? null}
						onValueChange={setChosen}
						aria-label="Workspace"
					>
						{workspaces.map(({ slug, name }) => (
							<Field key={slug} orientation="horizontal">
								<RadioGroupItem id={`${id}-${slug}`} value={slug} />
								<FieldLabel htmlFor={`${id}-${slug}`} className="wrap-anywhere">
									{name}
								</FieldLabel>
							</Field>
						))}
					</RadioGroup>
				</FieldSet>
				<AlertRegion>
					{error !== undefined && (
						<Alert variant="destructive">
							<OctagonXIcon aria-hidden="true" />
							<AlertTitle>Couldn’t connect GitHub</AlertTitle>
							<AlertDescription>
								{error}
								{chosen !== undefined && (
									<>
										{" "}
										If it fails again,{" "}
										<InlineLink
											tone="prose"
											render={
												<Link
													to="/w/$workspaceSlug/admin/integrations"
													params={{ workspaceSlug: chosen }}
												/>
											}
										>
											connect GitHub from Integrations
										</InlineLink>
										.
									</>
								)}
							</AlertDescription>
						</Alert>
					)}
				</AlertRegion>
			</CardContent>
			<CardFooter className="gap-2">
				<Button type="submit" disabled={chosen === undefined} pending={connecting}>
					{connecting ? "Connecting…" : "Connect"}
				</Button>
				<Link to="/" className={buttonVariants({ variant: "outline" })}>
					Go to Hephaestus
				</Link>
			</CardFooter>
		</form>
	);
}
