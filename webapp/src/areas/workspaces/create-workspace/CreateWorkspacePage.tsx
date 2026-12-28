import { Link } from "@tanstack/react-router";
import { InfoIcon } from "lucide-react";
import { useId } from "react";

import { type BrandIcon, GitHubIcon, GitLabIcon } from "@/components/icons/brand";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";

import { ProviderChoiceSkeleton } from "./CreateWorkspaceSkeletons";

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
	state: PanelState<{ adminOnly: true } | { providers: readonly WorkspaceProvider[] }>;
}

/** Each card links to its provider’s setup. The link name starts with the visible provider name. */
export function CreateWorkspacePage({ state }: CreateWorkspacePageProps) {
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const providers = state.status === "ready" && "providers" in state ? state.providers : undefined;
	return (
		<PageLayout width="reading">
			<PageHeader
				headingId={headingId}
				back={<PageBackLink render={<Link to="/" />}>Back to app</PageBackLink>}
				title="Create workspace"
				description={providers && providers.length > 0 ? "Choose your Git provider." : undefined}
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
					<AlertTitle>Only instance admins can create workspaces</AlertTitle>
					<AlertDescription>Ask an instance admin to create a workspace for you.</AlertDescription>
				</Alert>
			)}
			{providers?.length === 0 && (
				<Alert>
					<InfoIcon aria-hidden />
					<AlertDescription>
						No providers are available. Contact an instance admin.
					</AlertDescription>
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
												{name}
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
		</PageLayout>
	);
}
