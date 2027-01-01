import { EntryPageMarkdown } from "@/areas/learning/material/guidance/EntryPageMarkdown";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
	/** Runs at once. The route closes the sheet when the entry is taken. */
	onTake: (entry: CatalogRef) => void;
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
				<SheetBody aria-label={`Text of the ${kind.toLowerCase()}`}>
					{text.status === "loading" && (
						<div className="space-y-3">
							<Skeleton className="h-5 w-3/4" />
							<Skeleton className="h-40 w-full" />
						</div>
					)}
					{text.status === "error" && (
						<QueryErrorAlert
							title="We could not load this text"
							error={text.error}
							pending={text.pending}
							onRetry={text.onRetry}
						/>
					)}
					{text.status === "ready" && (
						<div className="space-y-4">
							{hasText(text.offered.text.summary) && (
								<p className="text-pretty">{text.offered.text.summary}</p>
							)}
							{hasText(text.offered.text.page) ? (
								<EntryPageMarkdown
									page={text.offered.text.page}
									pictures={text.offered.text.pictures}
									headingLevel={3}
								/>
							) : (
								<p className="text-muted-foreground">This {kind.toLowerCase()} has no page.</p>
							)}
						</div>
					)}
				</SheetBody>
				{entry !== null && text.status === "ready" && (
					<SheetFooter>
						{text.offered.taken && (
							<p className="text-sm text-pretty text-muted-foreground">
								This workspace has it. Its text here can differ from this one.
							</p>
						)}
						{text.offered.keyInUse && !text.offered.taken && <KeyInUse entry={entry} />}
						{canTake(text.offered) && (
							<>
								<p className="text-sm text-pretty text-muted-foreground">
									Members see it on Learning as soon as you take it.
								</p>
								<Button
									className="sm:self-start"
									pending={pending}
									disabled={disabled}
									data-agent-confirm={takeConfirmation(entry.name)}
									onClick={() => onTake(entry)}
								>
									{takeLabel(text.offered.material)}
								</Button>
							</>
						)}
					</SheetFooter>
				)}
			</SheetContent>
		</Sheet>
	);
}
