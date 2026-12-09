import { type LinkOptions, linkOptions } from "@tanstack/react-router";

import type { Practice, PracticeStanding } from "@tumaet/hephaestus-sdk/generated/types.gen";

import { practiceSetupLevelFor } from "@/components/admin/practices/practice-search";
import { detailSearch } from "@/components/layout/detail-drawer/detail-stack";
import { practiceLevel } from "@/components/practice-profile/practice-profile-search";
import type { Command } from "@/lib/commands/command-list";

/**
 * The headings of the pages that workspace data names, in this order, after the command list's own.
 */
export const DATA_PAGE_GROUPS = [
	"Practices",
	"Practice settings",
	"Repositories",
	"Members",
] as const;

export type DataPageGroup = (typeof DATA_PAGE_GROUPS)[number];

/**
 * A page that workspace data names, such as one practice. Its label comes from data, so it is not a
 * command: the browser assistant's `open_page` lists only the command list, never text from data
 * (ADR 0170 decision 7).
 */
export interface DataPage {
	kind: "data-page";
	/** Names the workspace and the record, so a recent entry from another workspace finds no page here. */
	id: string;
	label: string;
	group: DataPageGroup;
	keywords: readonly string[];
	link: LinkOptions;
}

/** A page that the palette can list under Recent: a command's page or a page that data names. */
export type PalettePage = Extract<Command, { kind: "page" }> | DataPage;

export interface DataPageInputs {
	workspaceSlug: string;
	/** At least an admin of the workspace. */
	isAdmin: boolean;
	practicesEnabled: boolean;
	/** The person's own practices, as their practice profile reads them. */
	practices?: readonly Pick<PracticeStanding, "slug" | "name">[];
	/** Every practice of the workspace, as Practice setup reads it. Only an admin can read it. */
	practiceSettings?: readonly (Pick<Practice, "slug" | "editedIn"> & {
		currentVersion: Pick<Practice["currentVersion"], "name">;
	})[];
	/** The repositories that the workspace monitors, as the GitHub or GitLab settings page reads them. */
	repositories?: readonly string[];
}

/**
 * The pages that the workspace's data names, for one person. Like the command list, it offers what
 * the sidebar offers for the same role: a member gets their practices, and only an admin gets the
 * administration pages, whatever data the caller passes.
 */
export function dataPages({
	workspaceSlug,
	isAdmin,
	practicesEnabled,
	practices = [],
	practiceSettings = [],
	repositories = [],
}: DataPageInputs): DataPage[] {
	const params = { workspaceSlug };
	const pages: DataPage[] = [];
	if (practicesEnabled) {
		for (const practice of practices) {
			pages.push({
				kind: "data-page",
				id: `practice:${workspaceSlug}:${practice.slug}`,
				label: practice.name,
				group: "Practices",
				keywords: ["practice"],
				link: linkOptions({
					to: "/w/$workspaceSlug/practice-profile",
					params,
					search: detailSearch(practiceLevel(practice.slug)),
				}),
			});
		}
	}
	if (!isAdmin) {
		return pages;
	}
	for (const practice of practiceSettings) {
		pages.push({
			kind: "data-page",
			id: `practice-settings:${workspaceSlug}:${practice.slug}`,
			label: practice.currentVersion.name ?? practice.slug,
			group: "Practice settings",
			keywords: ["practice", "setup", "edit"],
			link: linkOptions({
				to: "/w/$workspaceSlug/admin/practices",
				params,
				search: detailSearch(practiceSetupLevelFor(practice.slug, practice.editedIn)),
			}),
		});
	}
	for (const repository of repositories) {
		pages.push({
			kind: "data-page",
			id: `repository:${workspaceSlug}:${repository}`,
			label: repository,
			group: "Repositories",
			keywords: ["repository"],
			link: linkOptions({
				to: "/w/$workspaceSlug/admin/integrations/scm",
				params,
				search: { repository },
			}),
		});
	}
	return pages;
}

/** The members page's own limit on its search. */
const MEMBER_SEARCH_MAX_LENGTH = 200;

/**
 * The members page searched for the typed words. The server pages the members, so the palette holds
 * no list of them to filter: an admin finds a member through the page's own search.
 */
export function memberSearchPage(workspaceSlug: string, query: string): DataPage {
	const words = query.trim().slice(0, MEMBER_SEARCH_MAX_LENGTH);
	return {
		kind: "data-page",
		id: "member-search",
		label: `Search members for “${words}”`,
		group: "Members",
		keywords: [],
		link: linkOptions({
			to: "/w/$workspaceSlug/admin/members",
			params: { workspaceSlug },
			search: { q: words },
		}),
	};
}
