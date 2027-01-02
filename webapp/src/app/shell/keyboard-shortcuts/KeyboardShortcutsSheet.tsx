import { Fragment, useId } from "react";

import type { ShortcutSheetGroup } from "@/app/shell/commands/shortcut-sheet";
import { shortcutKeyCaps } from "@/app/shell/keyboard-shortcuts";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Kbd, KbdSequence } from "@/components/ui/kbd";
import { Switch } from "@/components/ui/switch";

export interface KeyboardShortcutsSheetProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Only commands available to this account and workspace. */
	groups: readonly ShortcutSheetGroup[];
	/** Show Command and Return on Apple keyboards. */
	apple: boolean;
	/** Applies to the question mark and page sequences, including when using speech input. */
	characterKeysOn: boolean;
	onCharacterKeysOnChange: (on: boolean) => void;
}

function Group({
	group,
	apple,
	disabled,
}: {
	group: ShortcutSheetGroup;
	apple: boolean;
	disabled: boolean;
}) {
	const headingId = useId();
	return (
		<section aria-labelledby={headingId} className="space-y-2">
			<h3 id={headingId} className="text-sm font-medium">
				{disabled ? `${group.heading} shortcuts off` : group.heading}
			</h3>
			<dl
				className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-2 data-disabled:text-muted-foreground"
				data-disabled={disabled || undefined}
			>
				{group.entries.map(({ id, label, shortcut }) => {
					const [first, second] = shortcutKeyCaps(shortcut, apple);
					return (
						<Fragment key={id}>
							<dt>{label}</dt>
							<dd className="flex justify-end">
								{second === undefined ? (
									<Kbd>{first}</Kbd>
								) : (
									<KbdSequence first={first} second={second} />
								)}
							</dd>
						</Fragment>
					);
				})}
			</dl>
		</section>
	);
}

/**
 * The list of keyboard shortcuts that this person can use, in a sheet.
 *
 * **Use it** once, in the app shell. It opens on `?` and from **Keyboard shortcuts** in Search.
 * **Not for** the shortcut of one control: show that beside the control with `Kbd`.
 *
 * The list follows the person's workspace, permissions and keyboard: an Apple keyboard reads ⌘ where
 * another reads Ctrl. A chevron between keys means to press them in order. The switch turns the
 * single-character shortcuts off, for people who use speech input.
 */
export function KeyboardShortcutsSheet({
	open,
	onOpenChange,
	groups,
	apple,
	characterKeysOn,
	onCharacterKeysOnChange,
}: KeyboardShortcutsSheetProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent className="sm:max-w-md" motion="none">
				<DialogHeader>
					<DialogTitle>Keyboard shortcuts</DialogTitle>
				</DialogHeader>
				<DialogBody className="flex flex-col gap-5">
					{groups.map((group) => (
						<Group
							key={group.heading}
							group={group}
							apple={apple}
							disabled={group.characterKeys === true && !characterKeysOn}
						/>
					))}
				</DialogBody>
				<DialogFooter>
					<Field orientation="horizontal">
						<FieldContent>
							<FieldLabel>Character key shortcuts</FieldLabel>
							<FieldDescription>
								Use ? and G shortcuts in this browser when you’re not typing.
							</FieldDescription>
						</FieldContent>
						<Switch checked={characterKeysOn} onCheckedChange={onCharacterKeysOnChange} />
					</Field>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}
