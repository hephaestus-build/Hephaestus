import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { ChevronDownIcon, DownloadIcon, Trash2Icon } from "lucide-react";
import { type ReactElement, type ReactNode, useId } from "react";

import { AiIcon } from "@/components/icons/concept-icons";
import { DocLink } from "@/components/patterns/details/DocLink";
import { sectionTitleVariants } from "@/components/patterns/page/section-title";
import { StickyBar } from "@/components/patterns/page/StickyBar";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemContent, ItemGroup, ItemMedia, ItemTitle } from "@/components/ui/item";
import {
	SectionIndex,
	SectionIndexBody,
	SectionIndexCurrent,
	SectionIndexLink,
} from "@/components/ui/section-index";
import { settingsAddress, settingsLink } from "@/domain/navigation/settings-pages";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import {
	type DocumentOutline,
	type DocumentSection,
	publishedOutline,
} from "./lib/document-outline";
import type { LegalContentState } from "./lib/legal";
import {
	NoticeTitle,
	OperatorDocument,
	OperatorSection,
	scrollToFragment,
} from "./OperatorDocument";
import { OperatorText, type SiteReader } from "./OperatorText";
import { SiteDocument, TEXT_COLUMN } from "./SiteDocument";

const NOTICE = "Privacy notice";

export interface PrivacyPageProps {
	reader: SiteReader;
	state: LegalContentState;
}

/** The operator's notice first, because they answer for the data, and beside it what a person can do here. */
export function PrivacyPage({ reader, state }: PrivacyPageProps) {
	const outline = publishedOutline(state);
	return (
		<SiteDocument page="privacy" reader={reader} width="document">
			{outline === undefined ? (
				<div className={cn("space-y-6", TEXT_COLUMN)}>
					<OperatorText page="privacy" reader={reader} state={state}>
						<p>
							Hephaestus can read your work in a connected project even if you have never signed in.
							You can ask the operator for a copy of your data or for erasure without an account.
						</p>
						<p>
							Look for contact details in the{" "}
							<InlineLink tone="prose" render={<Link to="/imprint" />}>
								{PAGE_LABELS.imprint}
							</InlineLink>
							. If you cannot find them, ask the organization that shared this address for its
							privacy contact.
						</p>
					</OperatorText>
					<YourData reader={reader} />
				</div>
			) : (
				<Notice reader={reader} outline={outline} />
			)}
		</SiteDocument>
	);
}

/** Links, and no heading: between the title of the notice and its sections, a heading would take the sections. */
function YourData({ reader, className }: { reader: SiteReader; className?: string }) {
	const labelId = useId();
	const visitor = reader === "signed-out";
	// Signed out, the address of the setting leads through the sign-in and comes back to it.
	const open = visitor ? settingsAddress : settingsLink;
	return (
		<nav aria-labelledby={labelId} className={cn("space-y-3 text-sm", className)}>
			<div>
				<p id={labelId} className={sectionTitleVariants({ size: "sm" })}>
					Your data
				</p>
				{visitor && <p className="mt-1 text-muted-foreground">Sign in to open these settings.</p>}
			</div>
			<ItemGroup variant="outline" render={<ul />}>
				<DataLink icon={<AiIcon />} link={<Link {...open("ai", "ai-choice")} />}>
					Your AI choice
				</DataLink>
				<DataLink icon={<DownloadIcon />} link={<Link {...open("account", "export")} />}>
					Export account data
				</DataLink>
				<DataLink icon={<Trash2Icon />} link={<Link {...open("account", "delete-account")} />}>
					Delete account
				</DataLink>
			</ItemGroup>
			<p>
				<DocLink doc="privacy">How Hephaestus uses your data</DocLink>
			</p>
		</nav>
	);
}

function DataLink({
	icon,
	link,
	children,
}: {
	icon: ReactNode;
	link: ReactElement;
	children: ReactNode;
}) {
	return (
		<li>
			<Item size="sm" render={link}>
				<ItemMedia variant="icon">{icon}</ItemMedia>
				<ItemContent>
					<ItemTitle>{children}</ItemTitle>
				</ItemContent>
			</Item>
		</li>
	);
}

/** The operator's text, with its contents at the start and your data at the end, or both above its sections. */
function Notice({ reader, outline }: { reader: SiteReader; outline: DocumentOutline }) {
	const { title = NOTICE, updated, intro, introHeadings, sections } = outline;
	const long = sections.length > 1;
	return (
		<SectionIndex>
			<div
				ref={scrollToFragment}
				className="grid grid-cols-[minmax(0,1fr)] items-start gap-x-10 gap-y-8 @5xl/surface:grid-cols-[minmax(0,1fr)_var(--container-xl)_minmax(0,1fr)]"
			>
				<div className="space-y-3 @5xl/surface:col-start-2">
					<NoticeTitle title={title} updated={updated} />
					{intro !== "" && <OperatorDocument headings={introHeadings}>{intro}</OperatorDocument>}
				</div>
				<YourData
					reader={reader}
					className="@5xl/surface:col-start-3 @5xl/surface:row-span-2 @5xl/surface:row-start-1"
				/>
				{long && (
					<nav
						aria-label="Contents"
						className="sticky top-6 hidden max-h-[calc(100dvh-3rem)] overflow-y-auto @5xl/surface:col-start-1 @5xl/surface:row-span-2 @5xl/surface:row-start-1 @5xl/surface:block"
					>
						<ol className="text-sm">
							{sections.map(({ id, label }) => (
								<li key={id}>
									<SectionIndexLink targetId={id} className="block">
										<span className="block border-s py-1.5 ps-3 text-pretty text-muted-foreground hover:text-foreground in-aria-[current=location]:border-foreground in-aria-[current=location]:text-foreground">
											{label}
										</span>
									</SectionIndexLink>
								</li>
							))}
						</ol>
					</nav>
				)}
				{long && <ContentsBar sections={sections} />}
				<SectionIndexBody className="min-w-0 @5xl/surface:col-start-2 [&_a]:scroll-mt-20">
					{sections.map((section) => (
						<OperatorSection key={section.id} section={section} />
					))}
				</SectionIndexBody>
			</div>
		</SectionIndex>
	);
}

/** Stays at the top while the reader scrolls: it names the present section and opens the list. */
function ContentsBar({ sections }: { sections: readonly DocumentSection[] }) {
	return (
		<StickyBar render={<nav aria-label="Contents" />} className="@5xl/surface:hidden">
			<DropdownMenu>
				<DropdownMenuTrigger render={<Button variant="outline" className="w-full" />}>
					<SectionIndexCurrent render={<span className="min-w-0 truncate" />}>
						{({ current }) => sections.find(({ id }) => id === current)?.label ?? "Contents"}
					</SectionIndexCurrent>
					<ChevronDownIcon data-icon="inline-end" className="ms-auto" aria-hidden />
				</DropdownMenuTrigger>
				<DropdownMenuContent className="w-(--anchor-width)">
					{sections.map(({ id, label }) => (
						<DropdownMenuItem key={id} render={<SectionIndexLink targetId={id} />}>
							<span className="in-aria-[current=location]:font-semibold">{label}</span>
						</DropdownMenuItem>
					))}
				</DropdownMenuContent>
			</DropdownMenu>
		</StickyBar>
	);
}
