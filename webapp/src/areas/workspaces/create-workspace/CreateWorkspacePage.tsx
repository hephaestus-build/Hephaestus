import { Link } from "@tanstack/react-router";
import { InfoIcon } from "lucide-react";
import { useId, useState } from "react";

import { type BrandIcon, GitHubIcon, GitLabIcon } from "@/components/icons/brand";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";

import { Button } from "@/components/ui/button";
import { WorkspaceDetailsFields } from "./ConfigureWorkspaceStep";
import { ProviderChoiceSkeleton } from "./CreateWorkspaceSkeletons";
import { workspaceDetailsSchema, type WorkspaceDetailsData } from "./schemas";

export type WorkspaceProvider = "github" | "gitlab";

const PROVIDERS = {
	github: {
		name: "GitHub",
		description: "Install the Hephaestus GitHub App and choose which repositories to monitor.",
		icon: GitHubIcon,
		to: "/workspaces/new/github",
	},
	gitlab: {
		name: "GitLab",
		description: "Connect with an access token and select a group to monitor.",
		icon: GitLabIcon,
		to: "/workspaces/new/gitlab",
	},
} as const satisfies Record<
	WorkspaceProvider,
	{ name: string; description: string; icon: BrandIcon; to: string }
>;

export interface CreateWorkspacePageProps {
	/** An instance admin must set up the workspace if the reader cannot create one. */
	onCreate: (details: WorkspaceDetailsData) => void;
	pending?: boolean;
	state: PanelState<{ adminOnly: true } | { providers: readonly WorkspaceProvider[] }>;
}

/** Each card links to its provider’s setup. The link name starts with the visible provider name. */
export function CreateWorkspacePage({
	state,
	onCreate,
	pending = false,
}: CreateWorkspacePageProps) {
	const headingId = useId();
	const [editing, setEditing] = useState(false);
	const [displayName, setName] = useState("");
	const [address, setAddress] = useState({ workspaceSlug: "", slugManuallyEdited: false });
	const retryRef = useFocusOnLeave(headingId);
	const providers = state.status === "ready" && "providers" in state ? state.providers : undefined;
	return (
		<PageLayout width="reading">
			<PageHeader
				headingId={headingId}
				back={<PageBackLink render={<Link to="/" />}>Back to app</PageBackLink>}
				title="Create workspace"
				description={providers ? "Choose how to start your workspace." : undefined}
			/>
			{state.status === "loading" && <ProviderChoiceSkeleton />}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the provider options"
					{...state}
					retryRef={retryRef}
				/>
			)}
			{state.status === "ready" && "adminOnly" in state && (
				<Alert>
					<InfoIcon aria-hidden />
					<AlertTitle>Workspace creation is admin-only</AlertTitle>
					<AlertDescription>Ask an instance admin to create a workspace for you.</AlertDescription>
				</Alert>
			)}
			{providers && providers.length > 0 && (
				<div className="grid gap-4 sm:grid-cols-2">
					{providers.map((provider) => {
						const { name, description, icon: Icon, to } = PROVIDERS[provider];
						return (
							<Card
								key={provider}
								variant="interactive"
								render={<Link to={to} />}
								className="only:col-span-full"
							>
								<CardHeader>
									<CardTitle
										render={
											<h2 className="flex items-center gap-2">
												<Icon className="size-6" aria-hidden />
												Start with {name}
											</h2>
										}
									/>
									<CardDescription>{description}</CardDescription>
								</CardHeader>
							</Card>
						);
					})}
				</div>
			)}
			{providers &&
				(editing ? (
					<form
						className="flex flex-col gap-4"
						onSubmit={(event) => {
							event.preventDefault();
							const details = workspaceDetailsSchema.safeParse({
								displayName,
								workspaceSlug: address.workspaceSlug,
							});
							if (details.success && !pending) {
								onCreate(details.data);
							}
						}}
					>
						<h2 className="text-lg font-medium">Start without code</h2>
						<WorkspaceDetailsFields
							state={{ displayName, ...address }}
							onName={setName}
							onSlug={(workspaceSlug, slugManuallyEdited) =>
								setAddress({ workspaceSlug, slugManuallyEdited })
							}
						/>
						<div className="flex gap-2">
							<Button type="submit" disabled={pending}>
								{pending ? "Creating workspace…" : "Create workspace"}
							</Button>
							<Button
								type="button"
								variant="outline"
								disabled={pending}
								onClick={() => setEditing(false)}
							>
								Cancel
							</Button>
						</div>
					</form>
				) : (
					<Card
						variant="interactive"
						render={<button type="button" onClick={() => setEditing(true)} />}
						className="text-left"
					>
						<CardHeader>
							<CardTitle>Start without code</CardTitle>
							<CardDescription>
								Choose a name and address. You can invite people and connect Slack or Outline from
								the workspace.
							</CardDescription>
						</CardHeader>
					</Card>
				))}
		</PageLayout>
	);
}
