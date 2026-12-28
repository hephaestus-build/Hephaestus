import { Link, type LinkOptions } from "@tanstack/react-router";
import { cn } from "cn";
import {
	BellIcon,
	ChevronLeftIcon,
	ChevronRightIcon,
	CircleUserRoundIcon,
	KeyRoundIcon,
	type LucideIcon,
	ShieldIcon,
	SlidersHorizontalIcon,
	SparklesIcon,
} from "lucide-react";
import { type ReactNode, type Ref, useRef, useState } from "react";

import { Button } from "@/components/ui/button";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import { FOCUS_RING } from "@/components/ui/focus";
import { SearchInput } from "@/components/ui/input-group";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useIsMobile } from "@/hooks/use-mobile";
import {
	FIRST_SETTINGS_SECTION,
	SETTINGS,
	SETTINGS_GROUPS,
	SETTINGS_LABELS,
	type SettingId,
	type SettingsSectionId,
	type SettingsView,
} from "@/lib/commands/settings-pages";

const SECTION_ICONS = {
	account: CircleUserRoundIcon,
	security: KeyRoundIcon,
	general: SlidersHorizontalIcon,
	notifications: BellIcon,
	ai: SparklesIcon,
	privacy: ShieldIcon,
} satisfies Record<SettingsSectionId, LucideIcon>;

export interface SettingsDialogProps {
	open: boolean;
	/** A section, or `menu`: the list of sections, which a wide window shows beside the first one. */
	view: SettingsView;
	/** The settings that this account has. Search finds no others. */
	available: readonly SettingId[];
	/** Where a section opens, or one setting in it. */
	linkTo: (section: SettingsSectionId, setting?: SettingId) => LinkOptions;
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
	onBack,
	onClose,
	finalFocus,
	children,
}: SettingsDialogProps) {
	const narrow = useIsMobile();
	const [query, setQuery] = useState("");
	if (!open && query !== "") {
		setQuery("");
	}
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
				// Not the search field, which would open the keyboard of a tablet and draws a ring for a mouse.
				initialFocus={narrow ? "content" : "[data-current]"}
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
							className="flex w-full flex-col gap-3 overflow-y-auto overscroll-contain bg-sidebar p-4 focus-visible:outline-hidden md:w-56 md:shrink-0 md:border-e md:p-3"
						>
							<SearchInput
								variant="quiet"
								aria-label="Search settings"
								placeholder="Search"
								value={query}
								onChange={(event) => setQuery(event.target.value)}
							/>
							{query.trim() === "" ? (
								<Sections
									current={section}
									linkTo={linkTo}
									linkRef={narrow ? keepFocusInPane : undefined}
								/>
							) : (
								<Results
									query={query}
									available={available}
									linkTo={linkTo}
									linkRef={narrow ? keepFocusInPane : undefined}
								/>
							)}
						</nav>
					)}
					{section !== undefined && (
						<section
							key={section}
							ref={pane}
							aria-label={SETTINGS_LABELS[section]}
							// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- The scroll region must stay keyboard-reachable when nothing inside it is.
							tabIndex={0}
							className="min-w-0 flex-1 overflow-y-auto overscroll-contain focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring"
						>
							<div className="p-4 pb-10 md:px-6 md:pt-5">
								{/* On a phone, the dialog itself has this title. */}
								<h3 className="pb-4 text-lg leading-snug font-semibold max-md:sr-only">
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
	"flex items-center gap-2.5 rounded-md px-2 text-sm text-sidebar-foreground hover:bg-sidebar-accent",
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
					{sections.map((section) => {
						const Icon = SECTION_ICONS[section];
						return (
							<li key={section}>
								<CurrentListItem
									itemId={section}
									render={
										<Link
											{...linkTo(section)}
											ref={linkRef}
											className={cn(
												LINK_CLASS,
												"h-11 data-current:bg-sidebar-accent data-current:font-medium md:h-8",
											)}
										/>
									}
								>
									<Icon aria-hidden className="size-4 shrink-0" />
									<span className="flex-1">{SETTINGS_LABELS[section]}</span>
									<ChevronRightIcon
										aria-hidden
										className="size-4 shrink-0 text-muted-foreground md:hidden"
									/>
								</CurrentListItem>
							</li>
						);
					})}
				</ul>
			))}
		</CurrentList>
	);
}

function Results({
	query,
	available,
	linkTo,
	linkRef,
}: SettingsLinksProps & Pick<SettingsDialogProps, "available"> & { query: string }) {
	const found = findSettings(query, available);
	return (
		<>
			<ul className="space-y-0.5">
				{found.map((id) => (
					<li key={id}>
						<Link
							{...linkTo(SETTINGS[id].section, id)}
							ref={linkRef}
							className={cn(LINK_CLASS, "min-h-11 py-1.5")}
						>
							<span className="grid min-w-0">
								<span className="wrap-anywhere">{SETTINGS[id].label}</span>
								<span className="text-xs text-muted-foreground">
									{SETTINGS_LABELS[SETTINGS[id].section]}
								</span>
							</span>
						</Link>
					</li>
				))}
			</ul>
			<p role="status" className="px-2 text-sm wrap-anywhere text-muted-foreground empty:hidden">
				{found.length === 0 ? `Nothing matches “${query.trim()}”.` : null}
			</p>
		</>
	);
}

/** Every word of the query, in the setting's own words or in the name of its section. */
function findSettings(query: string, available: readonly SettingId[]) {
	const words = query.toLowerCase().split(/\s+/u).filter(Boolean);
	return available.filter((id) => {
		const { section, label, keywords } = SETTINGS[id];
		const text = [SETTINGS_LABELS[section], label, ...keywords].join(" ").toLowerCase();
		return words.every((word) => text.includes(word));
	});
}
