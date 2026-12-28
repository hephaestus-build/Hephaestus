import { MessageSquareOffIcon, XIcon } from "lucide-react";
import { type ComponentProps, type ReactNode, useId, useState } from "react";

import { useArrived } from "@/components/patterns/details/drawer/use-arrived";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogContent, DialogTitle } from "@/components/ui/dialog";
import {
	Drawer,
	DrawerBody,
	DrawerClose,
	DrawerContent,
	DrawerHeader,
	DrawerTitle,
} from "@/components/ui/drawer";
import { FOCUS_RING } from "@/components/ui/focus";

export interface ThreadPanelProps {
	/** Moves focus to the heading on open, for a thread opened to read rather than to reply in. */
	focusHeading?: boolean;
	/**
	 * The width in `rem` of the region the conversation and the thread share, as the page measures
	 * it; undefined until it has. It already leaves out the sidebar and every other part of the page.
	 * In `rem`, the unit the column and the conversation are sized in, so larger text in the browser
	 * needs a wider region for the same column beside the same readable conversation.
	 */
	availableRem: number | undefined;
	onClose: () => void;
	/** The thread: its parent message, replies and composer, or the state that stands in for them. */
	children: ReactNode;
}

/** The side column's `w-[26rem]`, and the narrowest conversation that stays readable beside it. */
const COLUMN_REM = 26;
const CONVERSATION_MIN_REM = 24;

/**
 * The CSS pixels of one `rem`: the root font size, which the reader's text-size setting in the
 * browser changes. NaN where it cannot be read, which leaves a thread in the drawer.
 */
export function pixelsPerRem(): number {
	return Number.parseFloat(getComputedStyle(document.documentElement).fontSize);
}

/**
 * One thread beside the conversation. Where the region leaves the conversation at least
 * {@link CONVERSATION_MIN_REM} beside the column, the thread opens in a non-modal dialog in the
 * page layout. The main conversation stays usable. With less room, the thread opens in a drawer.
 */
export function ThreadPanel({
	focusHeading = false,
	availableRem,
	onClose,
	children,
}: ThreadPanelProps) {
	const beside = availableRem !== undefined && availableRem >= COLUMN_REM + CONVERSATION_MIN_REM;
	return beside ? (
		<ThreadAside focusHeading={focusHeading} onClose={onClose}>
			{children}
		</ThreadAside>
	) : (
		<ThreadDrawer onClose={onClose}>{children}</ThreadDrawer>
	);
}

/** Both layouts pass the close action through the same button. */
function CloseButton(props: ComponentProps<typeof Button>) {
	return (
		<Button variant="ghost" size="icon" aria-label="Close thread" {...props}>
			<XIcon />
		</Button>
	);
}

function ThreadAside({ focusHeading, onClose, children }: Omit<ThreadPanelProps, "availableRem">) {
	const headingId = useId();
	return (
		<aside
			aria-labelledby={headingId}
			className="flex min-h-0 w-[26rem] shrink-0 flex-col border-l border-border"
		>
			<Dialog
				modal={false}
				defaultOpen
				onOpenChangeComplete={(open) => {
					if (!open) {
						onClose();
					}
				}}
			>
				<DialogContent
					placement="inline"
					showCloseButton={false}
					initialFocus={focusHeading === true ? `#${headingId}` : "none"}
				>
					<div className="flex items-center justify-between gap-2 border-b border-border px-4 py-2">
						<DialogTitle id={headingId} tabIndex={-1} className={FOCUS_RING}>
							Thread
						</DialogTitle>
						<DialogClose render={<CloseButton />} />
					</div>
					<div className="flex min-h-0 flex-1 flex-col">{children}</div>
				</DialogContent>
			</Dialog>
		</aside>
	);
}

function ThreadDrawer({
	onClose,
	children,
}: Omit<ThreadPanelProps, "focusHeading" | "availableRem">) {
	const { arrived, mounted } = useArrived();
	// A cached thread can focus its reply field in the mount commit, before the drawer captures it.
	const [opener] = useState(() =>
		document.activeElement instanceof HTMLElement && document.activeElement !== document.body
			? document.activeElement
			: null,
	);
	// Every way out (Close, Escape, a press on the page, a swipe) shuts the drawer first, and the
	// thread leaves the address once the drawer has left, as a detail drawer level does. Leaving the
	// address first would unmount the drawer mid-exit, before it hands focus back.
	const [closing, setClosing] = useState(false);
	return (
		<Drawer
			open={arrived && !closing}
			swipeDirection="right"
			onOpenChange={(open) => {
				if (!open) {
					setClosing(true);
				}
			}}
			onOpenChangeComplete={(open) => {
				if (!open && closing && mounted.current) {
					onClose();
				}
			}}
		>
			<DrawerContent size="panel" finalFocus={() => opener}>
				<DrawerHeader className="flex-row items-center justify-between gap-2 px-4 py-2">
					<DrawerTitle>Thread</DrawerTitle>
					<DrawerClose render={<CloseButton />} />
				</DrawerHeader>
				{/* Not a tab stop of its own: the thread inside is the scroll region, and it is one. */}
				<DrawerBody className="flex flex-col p-0" tabIndex={-1}>
					{children}
				</DrawerBody>
			</DrawerContent>
		</Drawer>
	);
}

/**
 * Stands in for a thread the server does not know as the developer's, such as one from a wrong
 * link. A thread whose message was deleted is not this: it still opens, with its replies.
 */
export function ThreadGone() {
	return (
		<EmptyState
			variant="plain"
			icon={<MessageSquareOffIcon />}
			title="We could not find this thread"
			description="The link may be wrong, or the thread is not yours."
		/>
	);
}
