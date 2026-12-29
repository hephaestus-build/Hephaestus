import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useId } from "react";

import { getProvidersOptions } from "@/api/@tanstack/react-query.gen";
import { setupSource } from "@/areas/connections/lib/settings";
import { InstallActionSkeleton } from "@/areas/workspaces/create-workspace/CreateWorkspaceSkeletons";
import { DocLink } from "@/components/patterns/details/DocLink";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { OutboundMark } from "@/components/ui/inline-link";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { pageHead } from "@/lib/page-title";
import { readRetry } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

export const Route = createFileRoute("/_authenticated/workspaces/new/github")({
	head: pageHead("Connect GitHub"),
	component: GitHubSetupPage,
});

const GitHubIcon = setupSource("GITHUB").mark;

function GitHubSetupPage() {
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const providers = useQuery({
		...getProvidersOptions(),
		staleTime: 5 * 60 * 1000,
	});

	const appUrl = providers.data?.available.find((provider) => provider.kind === "GITHUB")?.setupUrl;
	return (
		<PageLayout width="reading">
			<PageHeader
				headingId={headingId}
				back={
					<PageBackLink render={<Link to="/workspaces/new" />}>
						Back to provider selection
					</PageBackLink>
				}
				title="Connect GitHub"
				description="Use the Hephaestus GitHub App to connect your organization."
			/>
			{providers.isPending && <InstallActionSkeleton />}
			{providers.isError && (
				<QueryErrorAlert
					title="We could not load the GitHub setup"
					error={providers.error}
					retryRef={retryRef}
					{...readRetry(providers)}
				/>
			)}
			{providers.isSuccess &&
				(hasText(appUrl) ? (
					<>
						<ol className="list-decimal space-y-2 ps-5 text-sm">
							<li>Install the Hephaestus GitHub App on your organization.</li>
							<li>Choose which repositories to monitor.</li>
							<li>
								{providers.data.creationPolicy === "SELF_SERVICE" ? (
									"Hephaestus creates the workspace and adds it to your sidebar."
								) : (
									<>
										In Hephaestus, adopt the installation under{" "}
										<strong>Instance administration → GitHub installations</strong>.
									</>
								)}
							</li>
						</ol>
						<Button
							className="self-start"
							render={<a href={appUrl} target="_blank" rel="noopener noreferrer" />}
						>
							{GitHubIcon && <GitHubIcon aria-hidden data-icon="inline-start" />}
							Install GitHub App
							<OutboundMark />
						</Button>
					</>
				) : (
					<Alert>
						<AlertTitle>GitHub App not configured</AlertTitle>
						<AlertDescription>
							This instance has no GitHub App installation URL. Ask your instance operator to{" "}
							<DocLink doc="githubAppSetup">set up the GitHub App</DocLink>.
						</AlertDescription>
					</Alert>
				))}
		</PageLayout>
	);
}
