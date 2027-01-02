import { useRef, useState } from "react";

import { EntryPageMarkdown } from "@/areas/learning/material/guidance/EntryPageMarkdown";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Sheet,
	SheetBody,
	SheetContent,
	SheetDescription,
	SheetFooter,
	SheetHeader,
	SheetTitle,
} from "@/components/ui/sheet";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { KeyInUse, canTake, takeConfirmation, takeLabel } from "./catalog-offer";
import type { CatalogRef, OfferedLearning } from "./learning-api";
import { learningKindName } from "./learning-words";

/** The text of the entry whose sheet is open, as the route read it. */
export type OfferedText = PanelState<{ offered: OfferedLearning }>;

export interface CatalogTextSheetProps {
	/** The entry whose text is open, as the list names it. `null` closes the sheet. */
	entry: CatalogRef | null;
	text: OfferedText;
	/** This entry is on its way into the workspace. */
	pending: boolean;
	/** Another entry is on its way into the workspace. */
	disabled: boolean;
	/**
	 * Runs at once, with the text that the admin read: the server takes its `offeredTag` and refuses
	 * if the catalog changed since. The route closes the sheet when the entry is taken. After a read
	 * that brought another tag, the sheet offers the take only when the admin asked for it again.
	 */
	onTake: (offered: OfferedLearning) => void;
	onOpenChange: (open: boolean) => void;
	/** Where the focus goes when the control that opened the sheet is gone. */
	finalFocus?: () => HTMLElement | null | undefined;
}

/**
 * The whole text of one entry of the catalog: its summary and its page with the pictures, as members
 * read it after the take. An admin reads it here first, and takes the entry from the same place.
 */
export function CatalogTextSheet({
	entry,
	text,
	pending,
	disabled,
	onTake,
	onOpenChange,
	finalFocus,
}: CatalogTextSheetProps) {
	const kind = entry === null ? "" : learningKindName(entry.kind);
	return (
		<Sheet open={entry !== null} onOpenChange={onOpenChange}>
			<SheetContent className="sm:max-w-xl" finalFocus={finalFocus}>
				<SheetHeader>
					<SheetTitle>{entry?.name}</SheetTitle>
					<SheetDescription>{kind} of the catalog</SheetDescription>
				</SheetHeader>
				{text.status === "ready" ? (
					<OfferedTextToRead
						key={entry?.key}
						entry={entry}
						kind={kind.toLowerCase()}
						offered={text.offered}
						pending={pending}
						disabled={disabled}
						onTake={onTake}
					/>
				) : (
					<SheetBody aria-label={`Text of the ${kind.toLowerCase()}`}>
						{text.status === "loading" ? (
							<div className="space-y-3">
								<Skeleton className="h-5 w-3/4" />
								<Skeleton className="h-40 w-full" />
							</div>
						) : (
							<QueryErrorAlert
								title="We could not load this text"
								error={text.error}
								pending={text.pending}
								onRetry={text.onRetry}
							/>
						)}
					</SheetBody>
				)}
			</SheetContent>
		</Sheet>
	);
}

function OfferedTextToRead({
	entry,
	kind,
	offered,
	pending,
	disabled,
	onTake,
}: Pick<CatalogTextSheetProps, "entry" | "pending" | "disabled" | "onTake"> & {
	kind: string;
	offered: OfferedLearning;
}) {
	// The tag of the text that the admin read. The take is for this text and no other.
	const [readTag, setReadTag] = useState(offered.offeredTag);
	const changed = readTag !== offered.offeredTag;
	const footer = useRef<HTMLDivElement>(null);
	const consequence = useRef<HTMLParagraphElement>(null);
	const keepFocusAfterChange = useFocusOnLeave(
		() => footer.current?.querySelector("button") ?? null,
	);
	const keepFocusAfterAgain = useFocusOnLeave(consequence);
	return (
		<>
			<SheetBody aria-label={`Text of the ${kind}`}>
				<div className="space-y-4">
					<AlertRegion priority="assertive">
						{changed && (
							<Alert variant="warning">
								<AlertTitle>
									{offered.material.length > 0
										? `The catalog changed this ${kind} or one of its practices while you read`
										: "The catalog changed this text while you read it"}
								</AlertTitle>
								<AlertDescription>
									Nothing is taken. The text here is the new one. Read it before you take it.
								</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
					{hasText(offered.text.summary) && <p className="text-pretty">{offered.text.summary}</p>}
					{hasText(offered.text.page) ? (
						<EntryPageMarkdown
							page={offered.text.page}
							pictures={offered.text.pictures}
							headingLevel={3}
						/>
					) : (
						<p className="text-muted-foreground">This {kind} has no page.</p>
					)}
				</div>
			</SheetBody>
			{entry !== null && (
				<SheetFooter ref={footer}>
					{offered.taken && (
						<p className="text-sm text-pretty text-muted-foreground">
							This workspace has it. Its text here can differ from this one.
						</p>
					)}
					{offered.keyInUse && !offered.taken && <KeyInUse entry={entry} />}
					{canTake(offered) && (
						<>
							<p
								ref={consequence}
								tabIndex={-1}
								className="text-sm text-pretty text-muted-foreground"
							>
								Members see it on Learning as soon as you take it.
							</p>
							{changed ? (
								<Button
									ref={keepFocusAfterAgain}
									variant="outline"
									className="sm:self-start"
									disabled={disabled}
									onClick={() => setReadTag(offered.offeredTag)}
								>
									Continue with this text
								</Button>
							) : (
								<Button
									ref={keepFocusAfterChange}
									className="sm:self-start"
									pending={pending}
									disabled={disabled}
									data-agent-confirm={takeConfirmation(entry.name)}
									onClick={() => onTake(offered)}
								>
									{takeLabel(offered.material)}
								</Button>
							)}
						</>
					)}
				</SheetFooter>
			)}
		</>
	);
}
