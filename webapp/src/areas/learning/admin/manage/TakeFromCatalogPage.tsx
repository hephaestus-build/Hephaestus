import { Library } from "lucide-react";
import { type ReactNode, type RefObject, useRef } from "react";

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

import { KeyInUse, RestoreShowsIt, canTake, takeConfirmation, takeLabel } from "./catalog-offer";
import { CatalogTextSheet, type OfferedText } from "./CatalogTextSheet";
import type { CatalogItem, CatalogRef } from "./learning-api";

export interface TakeFromCatalogPageProps {
	/** The way back to the list. */
	back: ReactNode;
	/** The competencies in the order of the catalog, then the material. */
	state: PanelState<{ items: readonly CatalogItem[] }>;
	/** The entry that is on its way into the workspace. */
	pendingKey: string | null;
	/** Runs at once. A competency brings its material that the workspace does not have yet. */
	onTake: (entry: CatalogRef) => void;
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
 * What the catalog of the instance offers to a workspace: each competency with its practices, and
 * the practices without a competency. An admin takes a competency with its practices, or one practice.
 * Members see a taken text at once, so each entry opens its whole text before the take. An entry
 * that the workspace took and archived is restored here, because a second take leaves it archived.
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
				description="Take a competency with its practices, or one practice alone. Members see what you take at once, and you can change each text afterwards."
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
					onTake={onTake}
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
}: Pick<TakeFromCatalogPageProps, "pendingKey" | "onTake" | "archivedKeys" | "onRestore"> & {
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
	const summaryByKey = new Map(items.map((item) => [item.key, item.summary]));
	const competencies = items.filter((item) => item.kind === "COMPETENCY");
	const placed = new Set(competencies.flatMap(({ material }) => material.map(({ key }) => key)));
	const loose = items.filter((item) => item.kind !== "COMPETENCY" && !placed.has(item.key));
	const groupProps = { summaryByKey, onRead, ...actions };
	return (
		<div className="space-y-8">
			{items.every((item) => item.taken) && (
				<p className="text-sm text-muted-foreground">
					This workspace has everything that the catalog offers.
				</p>
			)}
			{competencies.map((competency) => (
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
					entries={competency.material}
					{...groupProps}
				/>
			))}
			{loose.length > 0 && (
				<CatalogGroup
					title="Without a competency"
					description="A practice that you take from here stands under Other."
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
	summaryByKey,
	pendingKey,
	onTake,
	archivedKeys,
	onRestore,
	onRead,
}: Pick<TakeFromCatalogPageProps, "pendingKey" | "onTake" | "archivedKeys" | "onRestore"> & {
	title: ReactNode;
	description: string;
	/** The competency of the entries, or `null` for the entries that have none. */
	owner: CatalogItem | null;
	entries: readonly CatalogRef[];
	summaryByKey: ReadonlyMap<string, string>;
	onRead: (entry: CatalogRef, from: Opener) => void;
}) {
	const heading = useRef<HTMLHeadingElement>(null);
	const read = (entry: CatalogRef, button: HTMLElement) =>
		onRead(entry, { button, heading: heading.current });
	const busy = pendingKey !== null;
	const isArchived = (entry: CatalogRef) => entry.taken && archivedKeys.has(entry.key);
	const settled =
		owner?.taken === true && entries.every((entry) => entry.taken && !isArchived(entry));
	const actionsOf = (entry: CatalogRef, label: string, size?: "sm") => (
		<>
			{!entry.taken && <ReadButton entry={entry} size={size} onRead={read} />}
			{entry.taken && (
				<span className="text-sm text-muted-foreground">
					{isArchived(entry) ? "Taken, archived" : "Taken"}
				</span>
			)}
			{canTake(entry) && (
				<EntryAction
					entry={entry}
					heading={heading}
					size={size}
					pending={pendingKey === entry.key}
					disabled={busy}
					confirmation={takeConfirmation(entry.name)}
					onPress={onTake}
				>
					{label}
				</EntryAction>
			)}
			{isArchived(entry) && (
				<EntryAction
					entry={entry}
					heading={heading}
					size={size}
					pending={pendingKey === entry.key}
					disabled={busy}
					confirmation={`Show “${entry.name}” to members again.`}
					onPress={onRestore}
				>
					Restore
				</EntryAction>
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
						{actionsOf(owner, takeLabel(entries))}
					</div>
				)
			}
		>
			{owner?.keyInUse === true && !owner.taken && <KeyInUse entry={owner} />}
			{owner !== null && isArchived(owner) && <RestoreShowsIt />}
			{settled
				? entries.length > 0 && (
						<p className="text-sm text-muted-foreground">
							With {countOf(entries.length, "practice", "practices")}, all taken.
						</p>
					)
				: entries.length > 0 && (
						<ItemGroup role="list" variant="outline">
							{entries.map((entry) => (
								<Item key={entry.key} role="listitem" variant="row">
									<ItemContent>
										<ItemTitle>{entry.name}</ItemTitle>
										{hasText(summaryByKey.get(entry.key)) && (
											<ItemDescription className="text-pretty">
												{summaryByKey.get(entry.key)}
											</ItemDescription>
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
										{actionsOf(entry, "Take", "sm")}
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
	return (
		<Button variant="ghost" size={size} onClick={(event) => onRead(entry, event.currentTarget)}>
			Read
			<span className="sr-only"> {entry.name}</span>
		</Button>
	);
}

function EntryAction({
	entry,
	heading,
	size,
	pending,
	disabled,
	confirmation,
	onPress,
	children,
}: {
	entry: CatalogRef;
	/** The button goes when its write is done. The heading of its group takes the focus then. */
	heading: RefObject<HTMLElement | null>;
	size?: "sm";
	pending: boolean;
	disabled: boolean;
	/** What an agent confirms before it presses. */
	confirmation: string;
	onPress: (entry: CatalogRef) => void;
	children: string;
}) {
	const keepFocusOnGroup = useFocusOnLeave(heading);
	return (
		<Button
			ref={keepFocusOnGroup}
			variant="outline"
			size={size}
			pending={pending}
			disabled={disabled}
			data-agent-confirm={confirmation}
			onClick={() => onPress(entry)}
		>
			{children}
			<span className="sr-only"> {entry.name}</span>
		</Button>
	);
}
