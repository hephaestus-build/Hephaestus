import { Library } from "lucide-react";
import { type ReactNode, type RefObject, useRef } from "react";
import type { CatalogItem, CatalogRef, OfferedLearning } from "@/api/types.gen";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { GroupPill } from "@/domain/learning/GroupPill";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { countOf, hasText } from "@/lib/text";

import { KeyInUse, RestoreShowsIt } from "./catalog-offer";
import { CatalogTextSheet, type OfferedText } from "./CatalogTextSheet";
import { typeName } from "./entry-words";
import { canTake, helpersOf } from "./what-helps";

export interface TakeFromCatalogPageProps {
	/** The way back to the list. */
	back: ReactNode;
	/** Every entry that the catalog offers, competencies first and in their order. */
	state: PanelState<{ items: readonly CatalogItem[] }>;
	/** The entry that is on its way into the workspace, or on its way back to members. */
	pendingKey: string | null;
	/**
	 * Runs at once, from the open text and with that text: the server takes its `offeredTag`.
	 * Everything that helps with the entry and that the workspace does not have comes along.
	 */
	onTake: (offered: OfferedLearning) => void;
	/**
	 * The keys of the entries that are archived in the workspace, from its own list. The catalog calls
	 * such an entry taken, and a second take leaves it archived.
	 */
	archivedKeys: ReadonlySet<string>;
	/** Runs at once: members see the entry again. */
	onRestore: (entry: CatalogRef) => void;
	/** The entry whose whole text is open, with that text as the route read it. */
	reading: { entry: CatalogRef; text: OfferedText } | null;
	onRead: (entry: CatalogRef) => void;
	onCloseReading: () => void;
}

/**
 * What the catalog of the instance offers to a workspace: each competency with everything that helps
 * with it, step by step, and then the rest. An admin takes a competency with all of it, or one entry.
 * Members see a taken text at once, so a row opens the whole text, and the take is there and nowhere
 * else. An entry that the workspace took and archived is restored here, because a second take
 * leaves it archived.
 */
export function TakeFromCatalogPage({
	back,
	state,
	pendingKey,
	onTake,
	archivedKeys,
	onRestore,
	reading,
	onRead,
	onCloseReading,
}: TakeFromCatalogPageProps) {
	const opener = useRef<Opener | null>(null);
	// A take from the sheet can remove the button that opened it. The heading of its group is left.
	const afterReading = () => {
		const from = opener.current;
		return from?.button.isConnected === true ? from.button : from?.heading;
	};
	return (
		<PageLayout width="focused">
			<PageHeader
				back={back}
				title="Take from the catalog"
				description="Read a text, then take it. What helps with it comes along. Members see it at once, and you can change it afterwards."
			/>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading the catalog">
					<div className="space-y-6">
						<Skeleton className="h-48 w-full" />
						<Skeleton className="h-48 w-full" />
					</div>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the catalog"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<Catalog
					items={state.items}
					pendingKey={pendingKey}
					archivedKeys={archivedKeys}
					onRestore={onRestore}
					onRead={(entry, from) => {
						opener.current = from;
						onRead(entry);
					}}
				/>
			)}
			<CatalogTextSheet
				entry={reading?.entry ?? null}
				text={reading?.text ?? { status: "loading" }}
				along={
					reading === null || state.status !== "ready"
						? []
						: helpersOf(reading.entry.key, state.items).filter(canTake)
				}
				pending={reading !== null && pendingKey === reading.entry.key}
				disabled={pendingKey !== null}
				onTake={onTake}
				finalFocus={afterReading}
				onOpenChange={(open) => {
					if (!open) {
						onCloseReading();
					}
				}}
			/>
		</PageLayout>
	);
}

interface Opener {
	button: HTMLElement;
	heading: HTMLElement | null;
}

function Catalog({
	items,
	onRead,
	...actions
}: Pick<TakeFromCatalogPageProps, "pendingKey" | "archivedKeys" | "onRestore"> & {
	items: readonly CatalogItem[];
	onRead: (entry: CatalogRef, from: Opener) => void;
}) {
	if (items.length === 0) {
		return (
			<EmptyState
				icon={<Library />}
				title="The catalog offers nothing yet"
				headingLevel={2}
				description="An instance admin decides what the catalog offers to workspaces."
			/>
		);
	}
	const groups = items
		.filter((item) => item.type === "COMPETENCY")
		.map((competency) => ({ competency, entries: helpersOf(competency.key, items) }));
	const placed = new Set(groups.flatMap(({ entries }) => entries.map(({ key }) => key)));
	const loose = items.filter((item) => item.type !== "COMPETENCY" && !placed.has(item.key));
	const groupProps = { onRead, ...actions };
	return (
		<div className="space-y-8">
			{items.every((item) => item.taken) && (
				<p className="text-sm text-muted-foreground">
					This workspace has everything that the catalog offers.
				</p>
			)}
			{groups.map(({ competency, entries }) => (
				<CatalogGroup
					key={competency.key}
					title={
						<span className="flex min-w-0 items-center gap-2">
							<GroupPill
								size="md"
								slug={competency.key}
								icon={competency.icon}
								color={competency.color}
							/>
							{competency.name}
						</span>
					}
					description={competency.summary}
					owner={competency}
					entries={entries}
					{...groupProps}
				/>
			))}
			{loose.length > 0 && (
				<CatalogGroup
					title="More"
					description="These help with no competency of the catalog."
					owner={null}
					entries={loose}
					{...groupProps}
				/>
			)}
		</div>
	);
}

function CatalogGroup({
	title,
	description,
	owner,
	entries,
	pendingKey,
	archivedKeys,
	onRestore,
	onRead,
}: Pick<TakeFromCatalogPageProps, "pendingKey" | "archivedKeys" | "onRestore"> & {
	title: ReactNode;
	description: string;
	/** The competency of the entries, or `null` for the entries that have none. */
	owner: CatalogItem | null;
	entries: readonly CatalogItem[];
	onRead: (entry: CatalogRef, from: Opener) => void;
}) {
	const heading = useRef<HTMLHeadingElement>(null);
	const read = (entry: CatalogRef, button: HTMLElement) =>
		onRead(entry, { button, heading: heading.current });
	const isArchived = (entry: CatalogRef) => entry.taken && archivedKeys.has(entry.key);
	const settled =
		owner?.taken === true && entries.every((entry) => entry.taken && !isArchived(entry));
	const actionsOf = (entry: CatalogRef, size?: "sm") => (
		<>
			{!entry.taken && <ReadButton entry={entry} size={size} onRead={read} />}
			{entry.taken && (
				<span className="text-sm text-muted-foreground">
					{isArchived(entry) ? "Taken, archived" : "Taken"}
				</span>
			)}
			{isArchived(entry) && (
				<RestoreButton
					entry={entry}
					heading={heading}
					size={size}
					pending={pendingKey === entry.key}
					disabled={pendingKey !== null}
					onRestore={onRestore}
				/>
			)}
		</>
	);
	return (
		<Section
			level={2}
			headingRef={heading}
			title={title}
			description={hasText(description) ? description : undefined}
			actions={
				owner === null ? undefined : (
					<div className="ms-auto flex min-h-8 flex-wrap items-center gap-2">
						{actionsOf(owner)}
					</div>
				)
			}
		>
			{owner?.keyInUse === true && !owner.taken && <KeyInUse entry={owner} />}
			{owner !== null && isArchived(owner) && <RestoreShowsIt />}
			{settled
				? entries.length > 0 && (
						<p className="text-sm text-muted-foreground">
							With {countOf(entries.length, "text that helps", "texts that help")}, all taken.
						</p>
					)
				: entries.length > 0 && (
						<ItemGroup role="list" variant="outline">
							{entries.map((entry) => (
								<Item key={entry.key} role="listitem" variant="row">
									<ItemContent>
										<ItemTitle>
											{entry.name}
											<span className="text-xs font-normal text-muted-foreground">
												{typeName(entry.type)}
											</span>
										</ItemTitle>
										{hasText(entry.summary) && (
											<ItemDescription className="text-pretty">{entry.summary}</ItemDescription>
										)}
										{entry.keyInUse && !entry.taken && <KeyInUse entry={entry} />}
										{isArchived(entry) && <RestoreShowsIt />}
									</ItemContent>
									<ItemActions
										className={
											entry.taken && !isArchived(entry)
												? undefined
												: "max-sm:w-full max-sm:justify-end"
										}
									>
										{actionsOf(entry, "sm")}
									</ItemActions>
								</Item>
							))}
						</ItemGroup>
					)}
		</Section>
	);
}

function ReadButton({
	entry,
	size,
	onRead,
}: {
	entry: CatalogRef;
	size?: "sm";
	onRead: (entry: CatalogRef, button: HTMLElement) => void;
}) {
	// The take is in the text that opens. An entry whose key is in use can only be read.
	const takes = canTake(entry);
	return (
		<Button
			variant={takes ? "outline" : "ghost"}
			size={size}
			onClick={(event) => onRead(entry, event.currentTarget)}
		>
			{takes ? "Read and take" : "Read"}
			<span className="sr-only"> {entry.name}</span>
		</Button>
	);
}

function RestoreButton({
	entry,
	heading,
	size,
	pending,
	disabled,
	onRestore,
}: {
	entry: CatalogRef;
	/** The button goes when the entry is restored. The heading of its group takes the focus then. */
	heading: RefObject<HTMLElement | null>;
	size?: "sm";
	pending: boolean;
	disabled: boolean;
	onRestore: (entry: CatalogRef) => void;
}) {
	const keepFocusOnGroup = useFocusOnLeave(heading);
	return (
		<Button
			ref={keepFocusOnGroup}
			variant="outline"
			size={size}
			pending={pending}
			disabled={disabled}
			data-agent-confirm={`Show “${entry.name}” to members again.`}
			onClick={() => onRestore(entry)}
		>
			Restore
			<span className="sr-only"> {entry.name}</span>
		</Button>
	);
}
