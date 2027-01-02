import { getRouteApi, Link } from "@tanstack/react-router";
import { type ReactNode, use } from "react";

import { PageSectionContext } from "@/components/patterns/page/page-section";
import { Button } from "@/components/ui/button";
import { entryLabel } from "@/domain/navigation/navigation-labels";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/**
 * Heads both views of Work with the tabs of its sidebar entry, Yours and Workspace. My reviews is
 * a page of its own, so the head links to it.
 */
export function WorkHead({ children }: { children: ReactNode }) {
	const { workspaceSlug } = Route.useParams();
	const section = use(PageSectionContext);
	return (
		<PageSectionContext
			value={{
				title: entryLabel("activity"),
				tabs: section?.tabs ?? null,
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
