import type { ReactElement } from "react";
import { isAvailableReference } from "@/lib/item-reference";
import type { PanelState } from "@/lib/panel-state";
import { firstNonBlank } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { contributionWeekRows } from "./activity/activity-tally";
import type { WorkspacePeopleRow, WorkspacePeopleState } from "./activity/workspace-people";
import type { WorkItem } from "./work-reads";
import type { WorkListProps } from "./WorkList";

export interface GroupCount {
	tool: string;
	kind: string;
	label: string;
	count: number;
	link?: ReactElement;
}

export interface WorkTableGroup {
	key: string;
	name: string;
	person?: { avatarUrl?: string; login?: string; isYou?: boolean };
	mark?: ReactElement;
	detail?: string;
	link?: ReactElement;
	showAllLink?: ReactElement;
	rows: WorkListProps["state"];
	latest?: Date;
	weeks?: readonly number[];
	counts?: readonly GroupCount[];
}

export type WorkTableState = PanelState<{
	groups: readonly WorkTableGroup[];
	pinned?: WorkTableGroup;
	automation?: number;
	quiet?: number;
	stale?: boolean;
	refreshFailure?: RefreshFailure;
}>;

interface PeopleOptions {
	viewerId?: number;
	personLink?: (row: WorkspacePeopleRow) => ReactElement | undefined;
	showAllLink?: (row: WorkspacePeopleRow) => ReactElement | undefined;
}

/** Only the last item is available on the activity people read. A repository id is not an item address. */
export function peopleWorkTableState(
	state: WorkspacePeopleState,
	{ viewerId, personLink, showAllLink }: PeopleOptions = {},
): WorkTableState {
	if (state.status !== "ready") {
		return state;
	}
	const groups: WorkTableGroup[] = [];
	for (const row of state.people) {
		const { person, lastWork, weeks } = row.account;
		if (!lastWork) {
			continue;
		}
		const account = isAvailableReference(person.reference) ? person.reference : undefined;
		const name = firstNonBlank(account?.title, account?.nativeLabel) ?? row.name;
		const { work } = lastWork;
		const content: WorkItem[] = [];
		if (work && isAvailableReference(work.reference)) {
			const { reference } = work;
			content.push({
				id: reference.itemId ?? "",
				tool: reference.origin.provider,
				kind: reference.kind,
				reference,
				state: (reference.state?.code ?? work.state).toLowerCase(),
				draft: work.isDraft,
				labels: [],
				people: [],
				lastEventAt: lastWork.occurredAt,
			});
		}
		const login = account?.nativeLabel ?? (account ? person.login : undefined);
		groups.push({
			key: JSON.stringify([row.origin?.sourceKey, person.id]),
			name,
			person: { avatarUrl: account?.avatarUrl, login, isYou: viewerId === person.id },
			detail: [
				row.sourceKey === undefined ? undefined : row.origin?.name,
				login === name ? undefined : login,
			]
				.filter(Boolean)
				.join(" · "),
			link: row.canOpen ? personLink?.(row) : undefined,
			showAllLink: row.canOpen ? showAllLink?.(row) : undefined,
			rows: { status: "ready", page: { content } },
			latest: lastWork.occurredAt,
			weeks: contributionWeekRows(weeks, row.span)
				.slice(-12)
				.map((week) => week.count),
		});
	}
	groups.sort(
		(a, b) =>
			Number(b.person?.isYou === true) - Number(a.person?.isYou === true) ||
			(b.latest?.getTime() ?? 0) - (a.latest?.getTime() ?? 0),
	);
	return {
		status: "ready",
		groups,
		automation: state.automation.length,
		stale: state.stale,
		refreshFailure: state.refreshFailure,
	};
}
