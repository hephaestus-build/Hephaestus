import { Link } from "@tanstack/react-router";
import type { ReactElement } from "react";

import type { LearningRef } from "@/api/types.gen";
import { PageBack } from "@/components/patterns/details/PageBack";

type Named = Pick<LearningRef, "key" | "kind">;

const PAGES = {
	OUTCOME: "/w/$workspaceSlug/learning/outcomes/$key",
	ACTIVITY: "/w/$workspaceSlug/learning/activities/$key",
	RESOURCE: "/w/$workspaceSlug/learning/resources/$key",
} as const satisfies Record<LearningRef["kind"], string>;

const MANAGE_PAGES = {
	OUTCOME: "/w/$workspaceSlug/admin/learning/outcomes/$key",
	ACTIVITY: "/w/$workspaceSlug/admin/learning/activities/$key",
	RESOURCE: "/w/$workspaceSlug/admin/learning/resources/$key",
} as const satisfies Record<LearningRef["kind"], string>;

/** Links to the page of an entry, each without content. */
export function memberEntryLink(workspaceSlug: string) {
	return function entryLink({ key, kind }: Named): ReactElement {
		return <Link to={PAGES[kind]} params={{ workspaceSlug, key }} />;
	};
}

/** Links to the Manage page of an entry, each without content. */
export function manageEntryLink(workspaceSlug: string) {
	return function entryLink({ key, kind }: Named): ReactElement {
		return <Link to={MANAGE_PAGES[kind]} params={{ workspaceSlug, key }} />;
	};
}

/** Where a list under Manage leads: new texts of the catalog, and the catalog itself. */
export function catalogLinks(workspaceSlug: string) {
	const params = { workspaceSlug };
	return {
		releasesLink: <Link to="/w/$workspaceSlug/admin/learning/releases" params={params} />,
		catalogLink: <Link to="/w/$workspaceSlug/admin/learning/catalog" params={params} />,
	};
}

const LISTS = {
	OUTCOME: { path: "outcomes", name: "Outcomes" },
	ACTIVITY: { path: "activities", name: "Activities" },
	RESOURCE: { path: "resources", name: "Resources" },
} as const satisfies Record<LearningRef["kind"], unknown>;

/** The way back to the list of a kind, for members or under Manage. */
export function LearningBack({
	workspaceSlug,
	kind,
	manage = false,
}: {
	workspaceSlug: string;
	kind: LearningRef["kind"];
	manage?: boolean;
}) {
	const { path, name } = LISTS[kind];
	const learning = manage ? "admin/learning" : "learning";
	return (
		<PageBack
			parent={{ path: `/w/${encodeURIComponent(workspaceSlug)}/${learning}/${path}`, name }}
		/>
	);
}
