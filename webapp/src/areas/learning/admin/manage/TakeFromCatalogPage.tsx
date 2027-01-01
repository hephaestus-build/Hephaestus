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

import type { CatalogItem, CatalogRef } from "./learning-api";
import { learningKindName } from "./learning-words";

export interface TakeFromCatalogPageProps {
	/** The way back to the list. */
	back: ReactNode;
	/** The competencies in the order of the catalog, then the material. */
	state: PanelState<{ items: readonly CatalogItem[] }>;
	/** The entry that is on its way into the workspace. */
	pendingKey: string | null;
	/** Runs at once. A competency brings its material that the workspace does not have yet. */
	onTake: (entry: CatalogRef) => void;
}

/**
 * What the catalog of the instance offers to a workspace: each competency with its practices, and
 * the practices without a competency. An admin takes a competency with its practices, or one practice.
 */
export function TakeFromCatalogPage({ back, state, pendingKey, onTake }: TakeFromCatalogPageProps) {
	return (
		<PageLayout width="focused">
			<PageHeader
				back={back}
				title="Take from the catalog"
				description="Take a competency with its practices, or one practice alone. You can change each text afterwards."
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
				<Catalog items={state.items} pendingKey={pendingKey} onTake={onTake} />
			)}
		</PageLayout>
	);
}

const canTake = (entry: CatalogRef) => !entry.taken && !entry.keyInUse;

function Catalog({
	items,
	pendingKey,
	onTake,
}: Pick<TakeFromCatalogPageProps, "pendingKey" | "onTake"> & { items: readonly CatalogItem[] }) {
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
	const take = { summaryByKey, pendingKey, onTake };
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
					{...take}
				/>
			))}
			{loose.length > 0 && (
				<CatalogGroup
					title="Without a competency"
					description="A practice that you take from here stands under Other."
					owner={null}
					entries={loose}
					{...take}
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
}: {
	title: ReactNode;
	description: string;
	/** The competency of the entries, or `null` for the entries that have none. */
	owner: CatalogItem | null;
	entries: readonly CatalogRef[];
	summaryByKey: ReadonlyMap<string, string>;
	pendingKey: string | null;
	onTake: (entry: CatalogRef) => void;
}) {
	const heading = useRef<HTMLHeadingElement>(null);
	const busy = pendingKey !== null;
	const toTake = entries.filter(canTake);
	const settled = owner?.taken === true && entries.every((entry) => entry.taken);
	const taken = owner?.taken === true ? <Taken /> : undefined;
	return (
		<Section
			level={2}
			headingRef={heading}
			title={title}
			description={hasText(description) ? description : undefined}
			actions={
				owner !== null && canTake(owner) ? (
					<TakeButton
						entry={owner}
						heading={heading}
						pending={pendingKey === owner.key}
						disabled={busy}
						onTake={onTake}
					>
						{toTake.length === 0
							? "Take"
							: `Take with ${countOf(toTake.length, "practice", "practices")}`}
					</TakeButton>
				) : (
					taken
				)
			}
		>
			{owner?.keyInUse === true && !owner.taken && <KeyInUse entry={owner} />}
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
									</ItemContent>
									<ItemActions>
										{entry.taken && <Taken />}
										{canTake(entry) && (
											<TakeButton
												entry={entry}
												heading={heading}
												size="sm"
												pending={pendingKey === entry.key}
												disabled={busy}
												onTake={onTake}
											>
												Take
											</TakeButton>
										)}
									</ItemActions>
								</Item>
							))}
						</ItemGroup>
					)}
		</Section>
	);
}

function Taken() {
	return <span className="text-sm text-muted-foreground">Taken</span>;
}

function KeyInUse({ entry }: { entry: CatalogRef }) {
	const kind = learningKindName(entry.kind).toLowerCase();
	return (
		<p className="text-sm text-pretty text-muted-foreground">
			This workspace has its own {kind} with the key{" "}
			<span className="font-mono text-xs">{entry.key}</span>. To take this one, delete yours first.
		</p>
	);
}

function TakeButton({
	entry,
	heading,
	size,
	pending,
	disabled,
	onTake,
	children,
}: {
	entry: CatalogRef;
	/** The button goes when its entry is taken. The heading of its group takes the focus then. */
	heading: RefObject<HTMLElement | null>;
	size?: "sm";
	pending: boolean;
	disabled: boolean;
	onTake: (entry: CatalogRef) => void;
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
			data-agent-confirm={`Add “${entry.name}” to Learning of this workspace.`}
			onClick={() => onTake(entry)}
		>
			{children}
			<span className="sr-only"> {entry.name}</span>
		</Button>
	);
}
