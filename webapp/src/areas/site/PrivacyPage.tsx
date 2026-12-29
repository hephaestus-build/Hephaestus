import { Link } from "@tanstack/react-router";
import {
	BookOpenIcon,
	BrainCircuitIcon,
	ChevronDownIcon,
	DownloadIcon,
	Trash2Icon,
} from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { Section } from "@/components/patterns/page/Section";
import { StickyBar } from "@/components/patterns/page/StickyBar";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { InlineLink, OutboundMark } from "@/components/ui/inline-link";
import { Item, ItemContent, ItemGroup, ItemMedia, ItemTitle } from "@/components/ui/item";
import {
	SectionIndex,
	SectionIndexBody,
	SectionIndexCurrent,
	SectionIndexLink,
} from "@/components/ui/section-index";
import { settingsAddress, settingsLink } from "@/lib/commands/settings-pages";
import { docUrl } from "@/lib/docs-url";
import { hasText } from "@/lib/text";

import {
	type DocumentFacts,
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

/** First what a person can do about their data, then what the operator has to say about it. */
export function PrivacyPage({ reader, state }: PrivacyPageProps) {
	const outline = publishedOutline(state);
	return (
		<SiteDocument
			page="privacy"
			reader={reader}
			width="document"
			lead="What happens with your data on this server, and what you can do."
		>
			<YourData reader={reader} />
			{outline === undefined ? (
				<Section size="lg" title={NOTICE} className={TEXT_COLUMN}>
					<OperatorText
						name="privacy notice"
						reader={reader}
						state={state}
						askInstead="Ask the person who gave you access who is responsible for your data."
					/>
				</Section>
			) : (
				<Notice {...outline} />
			)}
		</SiteDocument>
	);
}

function YourData({ reader }: { reader: SiteReader }) {
	// Signed out, the address of the setting leads through the sign-in and comes back to it.
	const open = reader === "signed-out" ? settingsAddress : settingsLink;
	return (
		<Section size="lg" title="Your data" className={TEXT_COLUMN}>
			<ItemGroup variant="outline" render={<ul />}>
				<DataLink
					icon={<BookOpenIcon />}
					// oxlint-disable-next-line hephaestus/new-tab-link-says-so -- The mark stands in the title.
					link={<a href={docUrl("privacy")} target="_blank" rel="noopener noreferrer" />}
				>
					What Hephaestus knows about you
					<OutboundMark />
				</DataLink>
				<DataLink icon={<BrainCircuitIcon />} link={<Link {...open("ai", "ai-choice")} />}>
					Your AI choice
				</DataLink>
				<DataLink icon={<DownloadIcon />} link={<Link {...open("account", "export")} />}>
					Export data
				</DataLink>
				<DataLink icon={<Trash2Icon />} link={<Link {...open("account", "delete-account")} />}>
					Delete account
				</DataLink>
			</ItemGroup>
		</Section>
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
					<ItemTitle>
						<span>{children}</span>
					</ItemTitle>
				</ItemContent>
			</Item>
		</li>
	);
}

/** The operator's text with its contents at the start and its facts at the end, or both above it. */
function Notice({ title = NOTICE, intro, sections, facts }: DocumentOutline) {
	const long = sections.length > 1;
	return (
		<SectionIndex>
			<div
				ref={scrollToFragment}
				className="grid grid-cols-[minmax(0,1fr)] items-start gap-x-10 gap-y-6 @5xl/surface:grid-cols-[minmax(0,1fr)_var(--container-xl)_minmax(0,1fr)] @5xl/surface:gap-y-3"
			>
				<div className="@5xl/surface:col-start-2">
					<NoticeTitle title={title} updated={facts.updated} />
				</div>
				<Facts {...facts} />
				{long && (
					<nav
						aria-label="Contents"
						className="sticky top-6 hidden max-h-[calc(100dvh-3rem)] overflow-y-auto @5xl/surface:col-start-1 @5xl/surface:row-span-2 @5xl/surface:row-start-1 @5xl/surface:block"
					>
						<ol className="text-sm">
							{sections.map(({ id, label }) => (
								<li key={id}>
									<SectionIndexLink targetId={id} className="block">
										<span className="block border-s py-1.5 ps-3 text-pretty text-muted-foreground hover:text-foreground in-aria-[current=location]:border-foreground in-aria-[current=location]:font-medium in-aria-[current=location]:text-foreground">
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
					{intro !== "" && (
						<div>
							<OperatorDocument>{intro}</OperatorDocument>
						</div>
					)}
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

function Facts({ responsible, contact }: DocumentFacts) {
	if (!hasText(responsible) && !hasText(contact)) {
		return null;
	}
	return (
		<DescriptionList
			variant="grid"
			className="grid-cols-[repeat(auto-fit,minmax(min(100%,10rem),1fr))] @5xl/surface:col-start-3 @5xl/surface:row-span-2 @5xl/surface:row-start-1"
		>
			{hasText(responsible) && (
				<DescriptionListRow label="Responsible">{responsible}</DescriptionListRow>
			)}
			{hasText(contact) && (
				<DescriptionListRow label="Contact">
					<InlineLink tone="prose" href={`mailto:${contact}`}>
						{contact}
					</InlineLink>
				</DescriptionListRow>
			)}
		</DescriptionList>
	);
}
