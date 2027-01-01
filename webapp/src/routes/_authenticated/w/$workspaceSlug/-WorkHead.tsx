import { getRouteApi, Link } from "@tanstack/react-router";
import type { ReactNode } from "react";

import { WorkScopeControl } from "@/areas/context/queries/WorkScopeControl";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { Button } from "@/components/ui/button";
import type { PageView } from "@/lib/commands/navigation-entry";
import { rememberPageView } from "@/lib/commands/page-view";
import { entryLabel } from "@/lib/navigation-labels";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/**
 * Heads both views of Work with one control, Yours and Workspace, in place of the tabs of the
 * sidebar entry. My reviews is a page of its own, so the head links to it.
 */
export function WorkHead({ view, children }: { view: PageView; children: ReactNode }) {
	const { workspaceSlug } = Route.useParams();
	const navigate = Route.useNavigate();
	return (
		<PageSectionContext
			value={{
				title: entryLabel("activity"),
				tabs: (
					<WorkScopeControl
						scope={view}
						onScopeChange={(next) => {
							rememberPageView(workspaceSlug, "activity", next);
							// The other view is another page: it opens at its top, and only the period carries over.
							void navigate({ search: { view: next }, resetScroll: true });
						}}
					/>
				),
				actions: (
					<Button
						variant="outline"
						size="sm"
						render={<Link to="/w/$workspaceSlug/my-reviews" params={{ workspaceSlug }} />}
					>
						My reviews
					</Button>
				),
			}}
		>
			{children}
		</PageSectionContext>
	);
}
