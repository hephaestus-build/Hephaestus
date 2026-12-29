import { Link, type LinkOptions } from "@tanstack/react-router";
import { cn } from "cn";
import { ChevronLeftIcon, ChevronRightIcon } from "lucide-react";
import { type ReactNode, type Ref, useRef } from "react";

import { Button } from "@/components/ui/button";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import { FOCUS_RING } from "@/components/ui/focus";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useIsMobile } from "@/hooks/use-mobile";
import {
	FIRST_SETTINGS_SECTION,
	SETTINGS_GROUPS,
	SETTINGS_LABELS,
	type SettingId,
	type SettingsSectionId,
	type SettingsView,
} from "@/lib/commands/settings-pages";

import { SECTION_ICONS } from "./section-icons";
import { SettingsSearch } from "./SettingsSearch";

export interface SettingsDialogProps {
	open: boolean;
	/** A section, or `menu`: the list of sections, which a wide window shows beside the first one. */
	view: SettingsView;
	/** The settings that this account has. Search finds no others. */
	available: readonly SettingId[];
	/** Where a section opens, or one setting in it. */
	linkTo: (section: SettingsSectionId, setting?: SettingId) => LinkOptions;
	/** Goes where `linkTo` leads, for a result of the search. */
	onChoose: (section: SettingsSectionId, setting?: SettingId) => void;
	/** From a section to the list, on a phone. */
	onBack: () => void;
	onClose: () => void;
	/** Where focus goes on close, when the control that opened the dialog is gone. */
	finalFocus?: () => HTMLElement | null;
	/** The settings of the section. */
	children: ReactNode;
}

/**
 * The person's settings over the page they are on. A wide window shows the sections beside the one
 * that is open. A phone shows the list first, and then one section with a way back.
 */
export function SettingsDialog({
	open,
	view,
	available,
	linkTo,
	onChoose,
	onBack,
	onClose,
	finalFocus,
	children,
}: SettingsDialogProps) {
	const narrow = useIsMobile();
	const list = useRef<HTMLElement>(null);
	const pane = useRef<HTMLElement>(null);
	// On a phone, the list and a section replace each other, with the control that had focus.
	const keepFocusInPane = useFocusOnLeave(() => pane.current);
	const keepFocusInList = useFocusOnLeave(() => list.current);
	const wideView = view === "menu" ? FIRST_SETTINGS_SECTION : view;
	const section = narrow && view === "menu" ? undefined : wideView;
	const alone = narrow && section !== undefined;

	return (
		<Dialog
			open={open}
			onOpenChange={(next, details) => {
				if (!next) {
					// The address decides whether the dialog is open.
					details.cancel();
					onClose();
				}
			}}
		>
			<DialogContent
				size="panes"
				// A control would show a focus ring that a person with a mouse did not ask for, and the search
				// field would open the keyboard of a tablet.
				initialFocus="content"
				finalFocus={finalFocus}
			>
				<div className="flex h-12 shrink-0 items-center gap-1 border-b ps-4 pe-12 md:h-11">
					{alone && (
						<Button
							ref={keepFocusInList}
							variant="ghost"
							size="icon"
							className="-ms-3"
							aria-label="All settings"
							onClick={onBack}
						>
							<ChevronLeftIcon aria-hidden />
						</Button>
					)}
					<DialogTitle>{alone ? SETTINGS_LABELS[section] : "Settings"}</DialogTitle>
				</div>
				<div className="flex min-h-0 flex-1">
					{!alone && (
						<nav
							ref={list}
							tabIndex={-1}
							aria-label="Settings"
							className="relative flex w-full flex-col gap-3 overflow-y-auto overscroll-contain bg-sidebar p-4 focus-visible:outline-hidden md:w-56 md:shrink-0 md:border-e md:p-3"
						>
							<SettingsSearch available={available} onChoose={onChoose} />
							<Sections
								current={section}
								linkTo={linkTo}
								linkRef={narrow ? keepFocusInPane : undefined}
							/>
						</nav>
					)}
					{section !== undefined && (
						<section
							key={section}
							ref={pane}
							aria-label={SETTINGS_LABELS[section]}
							// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- The scroll region must stay keyboard-reachable when nothing inside it is.
							tabIndex={0}
							// Positioned, so that text for screen readers inside it cannot make the dialog itself scroll.
							className="relative min-w-0 flex-1 overflow-y-auto overscroll-contain focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring"
						>
							<div className="p-4 pb-10 md:px-8 md:pt-6">
								{/* On a phone, the dialog itself has this title. */}
								<h3 className="pb-6 text-xl font-semibold max-md:sr-only">
									{SETTINGS_LABELS[section]}
								</h3>
								<div className="space-y-8">{children}</div>
							</div>
						</section>
					)}
				</div>
			</DialogContent>
		</Dialog>
	);
}

interface SettingsLinksProps extends Pick<SettingsDialogProps, "linkTo"> {
	linkRef: Ref<HTMLAnchorElement> | undefined;
}

const LINK_CLASS = cn(
	"flex h-11 items-center gap-2.5 rounded-md px-2 text-sm text-sidebar-foreground hover:bg-sidebar-accent data-current:bg-sidebar-accent data-current:font-medium md:h-8 pointer-coarse:min-h-11",
	FOCUS_RING,
);

function Sections({
	current,
	linkTo,
	linkRef,
}: SettingsLinksProps & { current: SettingsSectionId | undefined }) {
	return (
		<CurrentList
			currentId={current}
			kind="page"
			render={<div className="divide-y *:py-2 first:*:pt-0" />}
		>
			{SETTINGS_GROUPS.map((sections) => (
				<ul key={sections[0]} className="space-y-0.5">
					{sections.map((section) => (
						<li key={section}>
							<SectionLink section={section} linkTo={linkTo} linkRef={linkRef} />
						</li>
					))}
				</ul>
			))}
		</CurrentList>
	);
}

function SectionLink({
	section,
	linkTo,
	linkRef,
}: SettingsLinksProps & { section: SettingsSectionId }) {
	const Icon = SECTION_ICONS[section];
	return (
		<CurrentListItem
			itemId={section}
			render={<Link {...linkTo(section)} ref={linkRef} className={LINK_CLASS} />}
		>
			<Icon aria-hidden className="size-4 shrink-0" />
			<span className="flex-1">{SETTINGS_LABELS[section]}</span>
			<ChevronRightIcon aria-hidden className="size-4 shrink-0 text-muted-foreground md:hidden" />
		</CurrentListItem>
	);
}
