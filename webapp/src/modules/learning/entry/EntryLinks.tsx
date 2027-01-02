import { keepFocus } from "@ui-sdk/core";
import { ArrowDownIcon, ArrowUpIcon } from "lucide-react";
import { type ReactElement, useId, useState } from "react";
import type { LearningRef } from "@/api/types.gen";

import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";

import { typeName } from "./entry-words";
import type { LinkSide, ListChange } from "./EntryLinksDialog";
import { LEARNING_STATE_DEFS } from "./manage-words";

const WORDS = {
	helpsWith: {
		title: "Helps with",
		description: "Members find this on the page of each one.",
		none: "It helps with nothing yet, so members find it only in its list.",
	},
	helpedBy: {
		title: "What helps",
		description: "Members see these on its page, in this order.",
		none: "Nothing helps with it yet.",
	},
} satisfies Record<LinkSide, object>;

export interface EntryLinksProps {
	entry: Record<LinkSide, readonly LearningRef[]>;
	side: LinkSide;
	/** A write of this entry is on its way. */
	busy: boolean;
	/** A link without content to the Manage page of an entry. */
	entryLink: (entry: LearningRef) => ReactElement;
	/** Left out where the list is chosen elsewhere. */
	onChoose?: () => void;
	/**
	 * The new order of what helps. Each move is one change. Answers whether it is made. Left out where
	 * there is no order to change.
	 */
	onOrder?: (change: ListChange) => Promise<boolean>;
	/** How a change here is made or saved. */
	note?: string;
}

/** What an entry helps with, or what helps with it. */
export function EntryLinks({
	entry,
	side,
	busy,
	entryLink,
	onChoose,
	onOrder,
	note = "A change here is saved at once.",
}: EntryLinksProps) {
	const id = useId();
	const refs = entry[side];
	const keys = refs.map(({ key }) => key);
	const [announcement, setAnnouncement] = useState("");
	const words = WORDS[side];
	const sorts = onOrder !== undefined && side === "helpedBy" && refs.length > 1;

	const move = (ref: LearningRef, from: number, by: -1 | 1) => {
		const to = from + by;
		const next = keys.filter((key) => key !== ref.key);
		next.splice(to, 0, ref.key);
		void onOrder?.({ from: keys, to: next }).then((saved) =>
			setAnnouncement(saved ? `Moved ${ref.name} to position ${to + 1} of ${keys.length}.` : ""),
		);
		// At the top and at the bottom, the arrow that was pressed has nothing more to do.
		const atEnd = to === 0 || to === keys.length - 1;
		const arrow = (by === -1) === atEnd ? "down" : "up";
		keepFocus(() => document.getElementById(`${id}-${arrow}-${ref.key}`) ?? undefined);
	};

	return (
		<Section
			level={2}
			title={words.title}
			description={refs.length > 0 ? `${words.description} ${note}` : undefined}
			actions={
				onChoose && (
					<Button variant="outline" size="sm" disabled={busy} onClick={onChoose}>
						{refs.length === 0 ? "Choose" : "Change"}
						<span className="sr-only">
							{side === "helpsWith" ? " what it helps with" : " what helps"}
						</span>
					</Button>
				)
			}
		>
			{refs.length === 0 ? (
				<p className="text-sm text-muted-foreground">{words.none}</p>
			) : (
				<ItemGroup role="list" variant="outline" aria-label={words.title}>
					{refs.map((ref, index) => (
						<Item key={ref.key} role="listitem" variant="row">
							<ItemContent>
								<ItemTitle>
									<InlineLink tone="inherit" render={entryLink(ref)}>
										{ref.name}
									</InlineLink>
									{ref.state !== "ACTIVE" && (
										<StatusBadge def={definitionFor(LEARNING_STATE_DEFS, ref.state)} />
									)}
								</ItemTitle>
								<ItemDescription>{typeName(ref.type)}</ItemDescription>
							</ItemContent>
							{sorts && (
								<ItemActions className="gap-0">
									<Button
										id={`${id}-up-${ref.key}`}
										variant="ghost"
										size="icon-sm"
										aria-label={`Move ${ref.name} up`}
										focusableWhenDisabled
										disabled={busy || index === 0}
										onClick={() => move(ref, index, -1)}
									>
										<ArrowUpIcon />
									</Button>
									<Button
										id={`${id}-down-${ref.key}`}
										variant="ghost"
										size="icon-sm"
										aria-label={`Move ${ref.name} down`}
										focusableWhenDisabled
										disabled={busy || index === refs.length - 1}
										onClick={() => move(ref, index, 1)}
									>
										<ArrowDownIcon />
									</Button>
								</ItemActions>
							)}
						</Item>
					))}
				</ItemGroup>
			)}
			{sorts && (
				<p role="status" className="sr-only">
					{announcement}
				</p>
			)}
		</Section>
	);
}
