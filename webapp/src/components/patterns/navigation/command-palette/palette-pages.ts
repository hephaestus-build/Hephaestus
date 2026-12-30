import { type LinkOptions, linkOptions } from "@tanstack/react-router";
import type { ReactElement } from "react";
import { hasText } from "@/lib/text";

import type { ActivityRepository, ProviderOrigin } from "@/api/types.gen";
import {
	type DetailStackEntry,
	detailSearch,
} from "@/components/patterns/details/drawer/detail-stack";
import type { Command } from "@/lib/commands/command-list";
import { isAvailableReference } from "@/lib/item-reference";

/**
 * The headings of the pages that workspace data names, in this order, after the command list's own.
 */
export const DATA_PAGE_GROUPS = [
	"My reviews",
	"Practices",
	"Practice settings",
	"Source control",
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
	heading?: string;
	mark?: ReactElement;
	keywords: readonly string[];
	link: LinkOptions;
}

/** A page that the palette can list under Recent: a command's page or a page that data names. */
export type PalettePage = Extract<Command, { kind: "page" }> | DataPage;

interface PracticeDestination {
	name: string;
	level: DetailStackEntry;
}

export interface DataPageInputs {
	workspaceSlug: string;
	/** At least an admin of the workspace. */
	isAdmin: boolean;
	practicesEnabled: boolean;
	/** The person's own practices, as their practice profile reads them. */
	practices?: readonly PracticeDestination[];
	/** Every practice of the workspace, as Practice setup reads it. Only an admin can read it. */
	practiceSettings?: readonly PracticeDestination[];
	/** Activity supplies the paths this reader can see. The workspace supplies their destinations. */
	repositories?: readonly ActivityRepository[];
	repositoryMark?: (reference: ActivityRepository["reference"]) => ReactElement;
	sources?: readonly (ProviderOrigin & { connectionId?: number })[];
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
	repositoryMark,
	sources = [],
}: DataPageInputs): DataPage[] {
	const params = { workspaceSlug };
	const pages: DataPage[] = [];
	if (practicesEnabled) {
		for (const practice of practices) {
			pages.push({
				kind: "data-page",
				id: `practice:${workspaceSlug}:${practice.level.id}`,
				label: practice.name,
				group: "Practices",
				keywords: ["practice"],
				link: linkOptions({
					to: "/w/$workspaceSlug/practices",
					params,
					search: { view: "yours", ...detailSearch(practice.level) },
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
			id: `practice-settings:${workspaceSlug}:${practice.level.id}`,
			label: practice.name,
			group: "Practice settings",
			keywords: ["practice", "setup", "edit"],
			link: linkOptions({
				to: "/w/$workspaceSlug/admin/practices",
				params,
				search: detailSearch(practice.level),
			}),
		});
	}
	for (const { reference } of repositories) {
		if (!isAvailableReference(reference) || !hasText(reference.path)) {
			continue;
		}
		const { origin, noun, path: repository } = reference;
		const source = sources.find(
			(site) => site.sourceKey === origin.sourceKey && site.provider === origin.provider,
		);
		if (!source) {
			continue;
		}
		const { connectionId } = source;
		const heading = [`${origin.name} ${noun.many}`, origin.host].filter(Boolean).join(" · ");
		pages.push({
			kind: "data-page",
			id: `repository:${JSON.stringify([workspaceSlug, origin.sourceKey, reference.id])}`,
			label: repository,
			group: "Source control",
			heading,
			mark: repositoryMark?.(reference),
			keywords: [noun.one, noun.many, origin.name, ...(hasText(origin.host) ? [origin.host] : [])],
			link: linkOptions({
				to: "/w/$workspaceSlug/admin/integrations",
				params,
				search: {
					repository,
					detail: connectionId === undefined ? undefined : [`connection:${connectionId}`],
				},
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
