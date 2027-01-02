import { useId, useRef, useState } from "react";
import type { CatalogRef, OfferedLearning } from "@/api/types.gen";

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
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { KeyInUse, takeConfirmation, takeLabel } from "./catalog-offer";
import { typeName, typeNoun } from "./entry-words";
import { EntryFacts } from "./EntryFacts";
import { EntryPageMarkdown } from "./EntryPageMarkdown";
import { canTake } from "./what-helps";

/** The text of the entry whose sheet is open, as the route read it. */
export type OfferedText = PanelState<{
	offered: OfferedLearning;
	/** Set when the latest read failed, so `offered` is the last known text. */
	refreshFailure?: RefreshFailure;
}>;

export interface CatalogTextSheetProps {
	/** The entry whose text is open, as the list names it. `null` closes the sheet. */
	entry: CatalogRef | null;
	text: OfferedText;
	/** What comes along with a take: everything that helps with the entry and is not in the workspace. */
	along: readonly CatalogRef[];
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
	along,
	pending,
	disabled,
	onTake,
	onOpenChange,
	finalFocus,
}: CatalogTextSheetProps) {
	const noun = entry === null ? "text" : typeNoun(entry.type);
	return (
		<Sheet open={entry !== null} onOpenChange={onOpenChange}>
			<SheetContent className="sm:max-w-xl" finalFocus={finalFocus}>
				<SheetHeader>
					<SheetTitle>{entry?.name}</SheetTitle>
					<SheetDescription>
						{entry !== null && `${typeName(entry.type)} of the catalog`}
					</SheetDescription>
				</SheetHeader>
				{text.status === "ready" ? (
					<OfferedTextToRead
						key={entry?.key}
						entry={entry}
						noun={noun}
						along={along}
						offered={text.offered}
						refreshFailure={text.refreshFailure}
						pending={pending}
						disabled={disabled}
						onTake={onTake}
					/>
				) : (
					<SheetBody aria-label={`Text of the ${noun}`}>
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
	noun,
	offered,
	refreshFailure,
	along,
	pending,
	disabled,
	onTake,
}: Pick<CatalogTextSheetProps, "entry" | "along" | "pending" | "disabled" | "onTake"> & {
	noun: string;
	offered: OfferedLearning;
	refreshFailure: RefreshFailure | undefined;
}) {
	// The tag of the text that the admin read. The take is for this text and no other.
	const [readTag, setReadTag] = useState(offered.offeredTag);
	const changed = readTag !== offered.offeredTag;
	const alongId = useId();
	const footer = useRef<HTMLDivElement>(null);
	const consequence = useRef<HTMLParagraphElement>(null);
	const keepFocusAfterChange = useFocusOnLeave(
		() => footer.current?.querySelector("button") ?? null,
	);
	const keepFocusAfterAgain = useFocusOnLeave(consequence);
	return (
		<>
			<SheetBody aria-label={`Text of the ${noun}`}>
				<div className="space-y-4">
					<AlertRegion priority="assertive">
						{changed && (
							<Alert variant="warning">
								<AlertTitle>The catalog changed this while you read it</AlertTitle>
								<AlertDescription>
									Nothing is taken. The text here is the new one. Read it before you take it.
								</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
					{refreshFailure !== undefined && (
						<QueryErrorAlert title="We could not refresh this text" {...refreshFailure} />
					)}
					{hasText(offered.text.summary) && <p className="text-pretty">{offered.text.summary}</p>}
					<EntryFacts text={offered.text} />
					{hasText(offered.text.page) && (
						<EntryPageMarkdown
							page={offered.text.page}
							pictures={offered.text.pictures}
							headingLevel={3}
						/>
					)}
					{canTake(offered) && along.length > 0 && (
						<section aria-labelledby={alongId} className="space-y-2 border-t pt-4">
							<h3 id={alongId} className="text-sm font-semibold">
								Comes along
							</h3>
							<ul className="space-y-1 text-sm">
								{along.map(({ key, type, name }) => (
									<li key={key}>
										{name} <span className="text-muted-foreground">({typeNoun(type)})</span>
									</li>
								))}
							</ul>
						</section>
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
								{along.length === 0
									? "Members see it on Learning as soon as you take it."
									: "Members see all of it on Learning as soon as you take it."}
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
									{takeLabel(along.length)}
								</Button>
							)}
						</>
					)}
				</SheetFooter>
			)}
		</>
	);
}
