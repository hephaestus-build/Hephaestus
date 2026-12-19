import { Fragment, useId } from "react";

import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Kbd } from "@/components/ui/kbd";
import { Switch } from "@/components/ui/switch";
import type { ShortcutSheetGroup } from "@/lib/commands/shortcut-sheet";
import {
	COMMAND_PALETTE_SHORTCUT,
	isPlainKeyShortcut,
	type KeyboardShortcut,
	shortcutKeyCaps,
	shortcutLabel,
} from "@/lib/keyboard-shortcuts";

export interface KeyboardShortcutsSheetProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** In the order to list them, from `shortcutSheet`. */
	groups: readonly ShortcutSheetGroup[];
	/** Whether to name the keys of an Apple keyboard, such as ⌘, or of any other keyboard, such as Ctrl. */
	apple: boolean;
	/**
	 * Whether `?` and G then a letter work. The sheet still lists them while they are off, and says so:
	 * it is where the person turns them back on.
	 */
	characterKeysOn: boolean;
	onCharacterKeysOnChange: (on: boolean) => void;
}

/** One key cap per press. A sequence reads "G then P", so nobody presses the two keys together. */
function Keys({
	shortcut,
	apple,
	off,
}: {
	shortcut: KeyboardShortcut;
	apple: boolean;
	off: boolean;
}) {
	const [first, then] = shortcutKeyCaps(shortcut, apple);
	return (
		<span className="flex items-center gap-1 text-xs text-muted-foreground">
			<Kbd>{first}</Kbd>
			{then !== undefined && (
				<>
					then <Kbd>{then}</Kbd>
				</>
			)}
			{off && <span>(off)</span>}
		</span>
	);
}

function Group({
	group,
	apple,
	characterKeysOn,
}: {
	group: ShortcutSheetGroup;
	apple: boolean;
	characterKeysOn: boolean;
}) {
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
							<Keys
								shortcut={entry.shortcut}
								apple={apple}
								off={
									group.formKeys !== true && !characterKeysOn && isPlainKeyShortcut(entry.shortcut)
								}
							/>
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
	characterKeysOn,
	onCharacterKeysOnChange,
}: KeyboardShortcutsSheetProps) {
	const switchId = useId();
	const switchHintId = useId();
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent className="sm:max-w-md" motion="none">
				<DialogHeader>
					<DialogTitle>Keyboard shortcuts</DialogTitle>
					<DialogDescription>
						{characterKeysOn
							? "Letters and the question mark work when no text field has focus."
							: "Letters and the question mark are off. Turn on character key shortcuts to use them."}
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="flex flex-col gap-5 py-1">
					{groups.map((group) => (
						<Group
							key={group.heading}
							group={group}
							apple={apple}
							characterKeysOn={characterKeysOn}
						/>
					))}
				</DialogBody>
				{/* Below the list, so the sheet still opens on the list and Space never flips the switch by accident. */}
				<DialogFooter className="sm:justify-start">
					<Field orientation="horizontal">
						<FieldContent>
							<FieldLabel htmlFor={switchId}>Character key shortcuts</FieldLabel>
							<FieldDescription id={switchHintId}>
								The question mark, and G then a letter. Turn them off if you use speech input or
								press keys by accident. {shortcutLabel(COMMAND_PALETTE_SHORTCUT, apple)} always
								opens Search. Only in this browser.
							</FieldDescription>
						</FieldContent>
						<Switch
							id={switchId}
							aria-describedby={switchHintId}
							checked={characterKeysOn}
							onCheckedChange={onCharacterKeysOnChange}
						/>
					</Field>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}
