import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useId } from "react";
import { z } from "zod";

import { StepIndicator } from "@/components/patterns/forms/StepIndicator";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { CREATION_STEPS } from "@/modules/organizations/workspaces/create/CreateWorkspacePage";
import { useWorkspaceInvitation } from "@/modules/organizations/workspaces/join/use-workspace-invitation";
import { WorkspaceInvitation } from "@/modules/organizations/workspaces/join/WorkspaceInvitation";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { OPENS_WORKSPACE } from "@/modules/platform/navigation/shared/open-confirmation";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

import { Integrations } from "./integrations/-Integrations";
import { integrationsSearch } from "./integrations/-integrations-search";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/setup")({
	head: workspaceAdminHead("Set up workspace"),
	validateSearch: z.object({
		...integrationsSearch,
		step: z.enum(["people"]).optional().catch(undefined),
	}),
	// A route's loader is in the entry, so the code that reads the draft loads with the form.
	loader: async (options) => {
		const { credentialLoader } = await import("@/modules/accounts/signin/credential-loader");
		return credentialLoader(options);
	},
	// A level consumes the draft. A cached answer would bring it back on a later visit.
	gcTime: 0,
	remountDeps: ({ params }) => params.workspaceSlug,
	component: WorkspaceSetupPage,
});

/** Steps two and three of creating a workspace. Each has its address, so a person can leave and return. */
function WorkspaceSetupPage() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const draft = Route.useLoaderData();
	const headingId = useId();
	const people = search.step === "people";
	const workspace = useQuery(workspaceDetailsOptions(workspaceSlug));
	const invitation = useWorkspaceInvitation(workspaceSlug, people);

	// A step replaces the control that opened it, so the heading takes the focus.
	const stepRef = useFocusOnLeave(headingId);

	return (
		<PageLayout width="reading">
			<PageHeader headingId={headingId} title={workspace.data?.displayName ?? workspaceSlug} />
			<StepIndicator steps={CREATION_STEPS} current={people ? 3 : 2} />
			{people ? (
				<>
					{invitation && <WorkspaceInvitation invitation={invitation} />}
					<div className="flex flex-wrap gap-2">
						<Button
							ref={stepRef}
							variant="outline"
							render={
								<Link
									to="."
									search={(previous) => ({ ...previous, step: undefined })}
									resetScroll
								/>
							}
						>
							Back
						</Button>
						<Button
							data-agent-confirm={OPENS_WORKSPACE}
							render={<Link to="/w/$workspaceSlug" params={{ workspaceSlug }} />}
						>
							Open workspace
						</Button>
					</div>
				</>
			) : (
				<>
					<Integrations
						workspaceSlug={workspaceSlug}
						search={search}
						draft={draft}
						headingId={headingId}
					/>
					<Button
						ref={stepRef}
						className="self-start"
						render={
							<Link
								to="."
								search={(previous) => ({ ...previous, detail: undefined, step: "people" })}
								resetScroll
							/>
						}
					>
						Continue
					</Button>
				</>
			)}
		</PageLayout>
	);
}
