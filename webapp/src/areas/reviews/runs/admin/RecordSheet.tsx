import { Fragment, type ReactNode } from "react";

import type { AccountRef } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { useSectionOpen } from "@/components/patterns/page/section-folds";
import { CopyButton } from "@/components/ui/copy-button";
import { DotSeparator } from "@/components/ui/separator";
import { RefGroup } from "@/domain/items/RefGroup";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import { accountName } from "@/domain/people/account-name";
import { hasText } from "@/lib/text";

import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";

/**
 * The parts of a record sheet in Practice reviews. A check puts its details before the
 * review metadata so a reader can start with the evidence. Each section remembers its fold
 * under its own key (`levelFoldKey`).
 */

export interface SheetStatusLineProps {
	/** The record's main status, from its vocabulary registry. */
	status: ReactNode;
	/** One more thing that changes how the record reads: "Marked incorrect", "Withdrawn". */
	flag?: ReactNode;
	/** The one number the record is known by: "5 min", "1 of 2 delivered". */
	figure?: ReactNode;
	/** The time that matters most for the record, with what happened then. */
	at?: { label: string; date: Date; utcDay?: boolean } | undefined;
}

/** The header's status line: the main status, one flag, one figure and one absolute time. */
export function SheetStatusLine({ status, flag, figure, at }: SheetStatusLineProps) {
	const parts: { key: string; node: ReactNode }[] = [{ key: "status", node: status }];
	if (flag !== undefined && flag !== null && flag !== false) {
		parts.push({ key: "flag", node: flag });
	}
	if (figure !== undefined && figure !== null && figure !== false) {
		parts.push({ key: "figure", node: <span className="tabular-nums">{figure}</span> });
	}
	if (at !== undefined) {
		parts.push({
			key: "at",
			node: (
				<span className="text-muted-foreground">
					{at.label}{" "}
					<ReviewDayTime at={at.date} utcDay={at.utcDay} className="text-foreground tabular-nums" />
				</span>
			),
		});
	}
	return (
		<span data-sheet-status className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm">
			{parts.map((part, index) => (
				<Fragment key={part.key}>
					{index > 0 && <DotSeparator muted />}
					<span className="inline-flex items-center gap-1.5">{part.node}</span>
				</Fragment>
			))}
		</span>
	);
}

export function ReviewActor({ account }: { account: AccountRef | null }) {
	if (account === null) {
		return "an account that no longer exists";
	}
	const identities = account.identities
		.map(({ reference }) => reference)
		.filter(isVisibleReference);
	if (identities.length === 0) {
		return accountName(account);
	}
	return (
		<>
			{hasText(account.displayName) && <>{account.displayName} </>}
			<RefGroup items={identities} level="short" />
		</>
	);
}

export const SHEET_SECTIONS = {
	what: "What it is",
	state: "State and history",
	details: "Details",
	technical: "Technical",
} as const;

/** One of the fixed sections of a sheet, named as every sheet names it. */
export function SheetSection({
	part,
	title,
	description,
	actions,
	foldKey,
	children,
}: {
	part: Exclude<keyof typeof SHEET_SECTIONS, "technical">;
	/** A name for the details, where "Details" says less than what they are: "Every practice". */
	title?: string;
	description?: ReactNode;
	actions?: React.ReactElement;
	/** Lets the admin fold the section away, kept per sheet and section (`levelFoldKey`). */
	foldKey?: string;
	children: ReactNode;
}) {
	return (
		<Section
			level={3}
			size="lg"
			title={title ?? SHEET_SECTIONS[part]}
			description={description}
			actions={actions}
			foldKey={foldKey}
			className="min-w-0"
			data-sheet-section={part}
		>
			{children}
		</Section>
	);
}

/** One event in a record's history. */
export interface SheetEvent {
	key: string;
	/** When it happened; an event without a time is listed after the timed ones, in its order. */
	at: Date | undefined;
	/** What happened, as a short phrase: "Marked incorrect", "Delivered as a summary comment". */
	title: ReactNode;
	/** Who did it, where a person did. */
	by?: AccountRef | null;
	/** The reason, a quote, a duration or a link out: anything the event needs to be read. */
	detail?: ReactNode;
	/** A small mark before the title: the event's tone icon. */
	icon?: ReactNode;
	/** `at` names only its UTC day, as a HIDDEN review's times do. */
	utcDay?: boolean;
}

/**
 * Every change of the record's state in one chronological list, oldest first, each with its
 * absolute time, who and why. It replaces the alerts, timelines and boxes a sheet once had: a past
 * event is said here once. `now` is one sentence about what the latest state means.
 */
export function SheetHistory({ events, now }: { events: readonly SheetEvent[]; now?: ReactNode }) {
	const timed = events
		.filter((event) => event.at !== undefined)
		.sort((left, right) => (left.at?.getTime() ?? 0) - (right.at?.getTime() ?? 0));
	const untimed = events.filter((event) => event.at === undefined);
	const ordered = [...timed, ...untimed];
	return (
		<div className="space-y-3">
			{/* The line runs through the middle of the dot column; each dot sits in its own column, centered on
			    the first text line (h-5 is the line height of text-sm), so icons and wrapped titles cannot move it. */}
			<ol
				aria-label="History"
				className="relative space-y-3 text-sm before:absolute before:inset-y-0 before:left-1 before:w-px before:-translate-x-1/2 before:bg-border"
			>
				{ordered.map((event) => (
					<li
						key={event.key}
						data-sheet-event
						className="relative grid min-w-0 grid-cols-[0.5rem_minmax(0,1fr)] gap-x-3"
					>
						<span aria-hidden className="flex h-5 items-center justify-center">
							<span className="size-2 shrink-0 rounded-full border-2 border-background bg-muted-foreground" />
						</span>
						<div className="min-w-0">
							<p className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
								<span className="inline-flex items-center gap-1.5 font-medium">
									{event.icon}
									{event.title}
								</span>
								{event.at !== undefined && (
									<ReviewDayTime
										at={event.at}
										utcDay={event.utcDay}
										className="text-muted-foreground tabular-nums"
									/>
								)}
								{event.by !== undefined && (
									<span className="text-muted-foreground">
										by <ReviewActor account={event.by} />
									</span>
								)}
							</p>
							{event.detail !== undefined && event.detail !== null && event.detail !== false && (
								<div className="mt-0.5 min-w-0 break-words text-muted-foreground">
									{event.detail}
								</div>
							)}
						</div>
					</li>
				))}
			</ol>
			{now !== undefined && now !== null && now !== false && <p className="text-sm">{now}</p>}
		</div>
	);
}

/** A labelled value of the Technical section, which an operator can copy. */
export interface TechnicalFact {
	label: string;
	value: ReactNode;
	/** The text the copy button puts on the clipboard; no button without one. */
	copy?: string | undefined;
}

export function SheetTechnical({
	facts,
	foldKey,
	defaultOpen = true,
	children,
}: {
	facts: readonly TechnicalFact[];
	/** Where the fold is kept (`levelFoldKey`); identifiers are what an admin folds away first. */
	foldKey: string;
	defaultOpen?: boolean;
	children?: ReactNode;
}) {
	const [open, onOpenChange] = useSectionOpen(foldKey, { defaultOpen });
	return (
		<Section
			level={3}
			size="lg"
			title={SHEET_SECTIONS.technical}
			fold={{ open, onOpenChange }}
			className="min-w-0"
			data-sheet-section="technical"
		>
			<div className="space-y-4">
				<DescriptionList variant="grid">
					{facts.map((fact) => (
						<DescriptionListRow key={fact.label} label={fact.label}>
							<span className="flex min-w-0 items-start gap-1">
								{/* An id is set a step smaller than the prose, so a whole one fits its column
								    beside the copy button instead of leaving its last characters alone on a
								    line of their own. */}
								<span className="min-w-0 break-all [&_code]:text-xs">{fact.value}</span>
								{fact.copy !== undefined && (
									<CopyButton value={fact.copy} aria-label={`Copy ${fact.label.toLowerCase()}`} />
								)}
							</span>
						</DescriptionListRow>
					))}
				</DescriptionList>
				{children}
			</div>
		</Section>
	);
}
