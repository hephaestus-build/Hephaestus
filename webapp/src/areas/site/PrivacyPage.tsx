import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import {
	BookOpenIcon,
	BrainCircuitIcon,
	ChevronDownIcon,
	DownloadIcon,
	Trash2Icon,
} from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { Section, sectionTitleVariants } from "@/components/patterns/page/Section";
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
	documentOutline,
	type DocumentSection,
	withoutDate,
} from "./lib/document-outline";
import type { LegalContentState } from "./lib/legal";
import { OperatorDocument, OperatorSection } from "./OperatorDocument";
import { OperatorText, type SiteReader } from "./OperatorText";
import { SiteDocument } from "./SiteDocument";

const COLUMN = "mx-auto w-full max-w-xl";
const NOTICE = "Privacy notice";

export interface PrivacyPageProps {
	reader: SiteReader;
	state: LegalContentState;
}

/** First what a person can do about their data, then what the operator has to say about it. */
export function PrivacyPage({ reader, state }: PrivacyPageProps) {
	return (
		<SiteDocument
			page="privacy"
			reader={reader}
			width="document"
			lead="What happens with your data on this server, and what you can do."
		>
			<YourData reader={reader} />
			{state.status === "ready" && state.content.source === "override" ? (
				<Notice markdown={state.content.markdown} />
			) : (
				<Section size="lg" title={NOTICE} className={COLUMN}>
					<OperatorText
						name="privacy notice"
						reader={reader}
						state={state}
						askInstead="Ask the person who gave you access who is responsible for your data."
					/>
				</Section>
			)}
		</SiteDocument>
	);
}

function YourData({ reader }: { reader: SiteReader }) {
	// Signed out, the address of the setting leads through the sign-in and comes back to it.
	const open = reader === "signed-out" ? settingsAddress : settingsLink;
	return (
		<Section size="lg" title="Your data" className={COLUMN}>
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
function Notice({ markdown }: { markdown: string }) {
	const { title = NOTICE, intro, sections, facts } = documentOutline(markdown);
	const long = sections.length > 1;
	return (
		<SectionIndex>
			<div className="grid grid-cols-[minmax(0,1fr)] items-start gap-x-10 gap-y-6 @5xl/surface:grid-cols-[minmax(0,1fr)_var(--container-xl)_minmax(0,1fr)] @5xl/surface:gap-y-3">
				<h2
					id="notice"
					className={cn(sectionTitleVariants({ size: "lg" }), "@5xl/surface:col-start-2")}
				>
					{title}
				</h2>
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
				<SectionIndexBody className="min-w-0 @5xl/surface:col-start-2">
					<div>
						<OperatorDocument>{withoutDate(intro)}</OperatorDocument>
					</div>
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
		<nav
			aria-label="Contents"
			className="sticky top-0 z-10 bg-background py-2 ps-(--navigation-button-inset,0px) @5xl/surface:hidden"
		>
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
		</nav>
	);
}

function Facts({ updated, responsible, contact }: DocumentFacts) {
	if (!hasText(updated) && !hasText(responsible) && !hasText(contact)) {
		return null;
	}
	return (
		<DescriptionList
			variant="grid"
			className="grid-cols-[repeat(auto-fit,minmax(min(100%,10rem),1fr))] @5xl/surface:col-start-3 @5xl/surface:row-span-2 @5xl/surface:row-start-1"
		>
			{hasText(updated) && <DescriptionListRow label="Last updated">{updated}</DescriptionListRow>}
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
