import type { ReactNode } from "react";
import type { CatalogContent, LearningType } from "@/api/types.gen";

import { Section } from "@/components/patterns/page/Section";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import { typeNoun } from "@/modules/learning/entry/entry-words";
import { EntryTextComparison } from "@/modules/learning/entry/EntryTextComparison";

import { changedBeside, type ShownCatalogEntry, shownText } from "./catalog-entry";

export interface ReleasedTextProps {
	/** As the server has it, without what the admin is writing. */
	entry: ShownCatalogEntry;
	/** The name of an entry of the catalog, for what helps. */
	nameOf: (key: string) => string;
	/** The page holds changes that are not saved, so the comparison is not about the text on the screen. */
	unsaved: boolean;
	pending: "KEEP" | "RESET" | null;
	/** A write of this entry is on its way. */
	busy: boolean;
	/** The id of the element that takes the focus when a decision ends this section. */
	decidedFocusId: string;
	/** The parent asks first, because the text that was written here does not come back. */
	onTake: () => void;
	onKeep: () => void;
}

/**
 * How the text that was written here stands to the one from Hephaestus. A new one waits for a
 * decision. An earlier decision can be looked at and taken back. Nothing for a text that Hephaestus
 * brings as it is, and for one that it never had.
 */
export function ReleasedText({
	entry: { type, state, content, released },
	nameOf,
	...decision
}: ReleasedTextProps) {
	const noun = typeNoun(type);
	if (state === "NO_LONGER_RELEASED") {
		return (
			<Alert>
				<AlertTitle>Hephaestus no longer brings this {noun}</AlertTitle>
				<AlertDescription>
					The text that was written here stays in the catalog until you delete it.
				</AlertDescription>
			</Alert>
		);
	}
	if (released === null || (state !== "RELEASE_WAITING" && state !== "CHANGED_HERE")) {
		return null;
	}
	const comparison = <Comparison content={content} released={released} nameOf={nameOf} />;
	if (state === "CHANGED_HERE") {
		return (
			<Collapsible>
				<h2>
					<CollapsibleSummary>Compare with the text from Hephaestus</CollapsibleSummary>
				</h2>
				<CollapsibleContent className="space-y-4 pt-3">
					{comparison}
					<Decision {...decision} type={type} />
				</CollapsibleContent>
			</Collapsible>
		);
	}
	return (
		<Section
			level={2}
			title={`Hephaestus has a new text for this ${noun}`}
			description="Workspaces get yours until you decide."
		>
			<Collapsible defaultOpen>
				<CollapsibleSummary>Compare the two texts</CollapsibleSummary>
				<CollapsibleContent className="pt-3">{comparison}</CollapsibleContent>
			</Collapsible>
			<Decision {...decision} type={type} waits />
		</Section>
	);
}

function Comparison({
	content,
	released,
	nameOf,
}: Pick<ReleasedTextProps, "nameOf"> & { content: CatalogContent; released: CatalogContent }) {
	return (
		<EntryTextComparison
			ours={shownText(content)}
			offered={shownText(released)}
			beside={changedBeside(content, released, nameOf)}
		/>
	);
}

function Decision({
	type,
	waits = false,
	unsaved,
	pending,
	busy,
	decidedFocusId,
	onTake,
	onKeep,
}: Omit<ReleasedTextProps, "entry" | "nameOf"> & {
	type: LearningType;
	/** The text is newer than the last decision, so the admin can also keep ours. */
	waits?: boolean;
}): ReactNode {
	const keepFocusAfterTake = useFocusOnLeave(decidedFocusId);
	const keepFocusAfterKeep = useFocusOnLeave(decidedFocusId);
	const disabled = busy || unsaved;
	return (
		<div className="space-y-2">
			<div className="flex flex-wrap gap-2">
				<Button
					ref={keepFocusAfterTake}
					variant="outline"
					size="sm"
					pending={pending === "RESET"}
					disabled={disabled}
					onClick={onTake}
				>
					{waits ? "Take the new text" : "Use the text from Hephaestus"}
				</Button>
				{waits && (
					<Button
						ref={keepFocusAfterKeep}
						variant="outline"
						size="sm"
						pending={pending === "KEEP"}
						disabled={disabled}
						data-agent-confirm={`Keeps the text of this ${typeNoun(type)} that was written here.`}
						onClick={onKeep}
					>
						Keep ours
					</Button>
				)}
			</div>
			{unsaved && (
				<p className="text-sm text-muted-foreground">Save your changes before you decide.</p>
			)}
		</div>
	);
}
