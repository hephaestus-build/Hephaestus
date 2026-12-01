import { Fragment, useId } from "react";

import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Kbd } from "@/components/ui/kbd";
import type { ShortcutSheetGroup } from "@/lib/commands/shortcut-sheet";
import { type KeyboardShortcut, shortcutKeyCaps } from "@/lib/keyboard-shortcuts";

export interface KeyboardShortcutsSheetProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** In the order to list them, from `shortcutSheet`. */
	groups: readonly ShortcutSheetGroup[];
	/** Whether to name the keys of an Apple keyboard, such as ⌘, or of any other keyboard, such as Ctrl. */
	apple: boolean;
}

/** One key cap per press. A sequence reads "G then P", so nobody presses the two keys together. */
function Keys({ shortcut, apple }: { shortcut: KeyboardShortcut; apple: boolean }) {
	const [first, then] = shortcutKeyCaps(shortcut, apple);
	return (
		<span className="flex items-center gap-1 text-xs text-muted-foreground">
			<Kbd>{first}</Kbd>
			{then !== undefined && (
				<>
					then <Kbd>{then}</Kbd>
				</>
			)}
		</span>
	);
}

function Group({ group, apple }: { group: ShortcutSheetGroup; apple: boolean }) {
	const headingId = useId();
	return (
		<section aria-labelledby={headingId} className="flex flex-col gap-2">
			<h3 id={headingId} className="text-xs font-medium text-muted-foreground">
				{group.heading}
			</h3>
			<dl className="grid grid-cols-[1fr_auto] items-center gap-x-4 gap-y-2">
				{group.entries.map((entry) => (
					<Fragment key={entry.id}>
						<dt>{entry.label}</dt>
						<dd className="justify-self-end">
							<Keys shortcut={entry.shortcut} apple={apple} />
						</dd>
					</Fragment>
				))}
			</dl>
		</section>
	);
}

/** Every keyboard shortcut that the reader can use, under the palette's headings. */
export function KeyboardShortcutsSheet({
	open,
	onOpenChange,
	groups,
	apple,
}: KeyboardShortcutsSheetProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent className="sm:max-w-md" motion="none">
				<DialogHeader>
					<DialogTitle>Keyboard shortcuts</DialogTitle>
					<DialogDescription>
						Letters and the question mark work when no text field has focus.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="flex flex-col gap-5 py-1">
					{groups.map((group) => (
						<Group key={group.heading} group={group} apple={apple} />
					))}
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}
