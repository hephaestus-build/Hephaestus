import type { ReactNode } from "react";
import { InlineLink } from "@/components/ui/inline-link";
import type { ItemLinks, NativeWorkProps } from "@/integrations/define-integration";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank, hasText } from "@/lib/text";
import type { WorkListItem, WorkPerson } from "./work-list-item";

export function workPeople(
	item: WorkListItem | undefined,
	role: WorkPerson["role"],
	personLink: ItemLinks["personLink"],
) {
	const people = item?.people.filter(({ person }) => isAvailableReference(person.account)) ?? [];
	return people
		.filter((entry) => entry.role === role)
		.map(({ person }) => (
			<InlineLink
				key={person.key}
				render={hasText(person.key) ? personLink?.(person.key) : undefined}
				tone="inherit"
			>
				<bdi>{person.name}</bdi>
			</InlineLink>
		));
}
/** Use the keys that came with this row. A tool login or project path is not a workspace address. */
export function workListLinks(
	item: WorkListItem | undefined,
	{ personLink, placeLink }: ItemLinks,
) {
	const roleLinks = (role: WorkPerson["role"]) => workPeople(item, role, personLink);
	const reviewers = roleLinks("reviewer");
	const assignees = roleLinks("assignee");
	return {
		place: item && hasText(item.place) ? placeLink?.(item.place) : undefined,
		author: roleLinks("author")[0],
		roles: (
			<>
				{reviewers.length > 0 && (
					<span className="inline-flex flex-wrap gap-x-1">Reviewers {reviewers}</span>
				)}
				{assignees.length > 0 && (
					<span className="inline-flex flex-wrap gap-x-1">Assigned to {assignees}</span>
				)}
			</>
		),
	};
}

export function workMetadata(
	props: NativeWorkProps,
	title: string,
	branch: (name: string) => ReactNode,
	time: (when: Date) => ReactNode,
) {
	const { item: data, reference, hidePlace, reason } = props;
	const item = "tool" in data ? data : undefined;
	const { place, nativeLabel: number } = reference;
	const links = workListLinks(item, props);
	const requested = item?.reviewRequestedAt ? time(item.reviewRequestedAt) : undefined;
	const name =
		hidePlace !== true && isAvailableReference(place)
			? firstNonBlank(place.path, place.nativeLabel, place.title)
			: undefined;
	const address = (name !== undefined || (hasText(number) && number !== title)) && (
		<bdi dir="ltr">
			{links.place && name !== undefined ? (
				<InlineLink render={links.place} tone="inherit">
					{name}
				</InlineLink>
			) : (
				name
			)}
			{number !== title && number}
		</bdi>
	);
	return {
		address,
		/** When the review was asked for, for a row that draws the request as its reason. */
		requested: reason === "requests" ? requested : undefined,
		attribution: (author: string | undefined, verb: "created" | "opened") => {
			const byline = links.author ?? (author === undefined ? undefined : <bdi>{author}</bdi>);
			const at = "tool" in data ? data.openedAt : data.createdAt;
			if (!at) {
				return byline;
			}
			return (
				<span>
					{verb} {time(at)}
					{byline && <> by {byline}</>}
				</span>
			);
		},
		extra: item && (
			<>
				{codeDetails(item, branch)}
				{item.mergedAt ? (
					<span>merged {time(item.mergedAt)}</span>
				) : (
					item.closedAt && <span>closed {time(item.closedAt)}</span>
				)}
				{reason !== "requests" && requested !== undefined && (
					<span>Review requested {requested}</span>
				)}
				{links.roles}
			</>
		),
	};
}

function codeDetails(item: WorkListItem, branch: (name: string) => ReactNode) {
	const { sourceBranch, targetBranch, milestone, commentCount } = item;
	return (
		<>
			{hasText(sourceBranch) && hasText(targetBranch) && (
				<span className="min-w-0 wrap-anywhere">
					{branch(sourceBranch)} → {branch(targetBranch)}
				</span>
			)}
			{hasText(milestone) && (
				<span>
					Milestone <bdi>{milestone}</bdi>
				</span>
			)}
			{commentCount !== undefined && (
				<span>{commentCount === 1 ? "1 comment" : `${formatNumber(commentCount)} comments`}</span>
			)}
		</>
	);
}
