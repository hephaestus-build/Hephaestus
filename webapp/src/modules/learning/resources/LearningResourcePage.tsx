import type { ReactElement } from "react";
import type { LearningEntry, LearningPlace } from "@/api/types.gen";

import { Button } from "@/components/ui/button";
import { OutboundMark } from "@/components/ui/inline-link";

import { typeIcon, typeName } from "@/modules/learning/entry/entry-words";
import {
	EntryPageFrame,
	type EntryPageProps,
	EntryText,
	HelpsWith,
	WhatHelps,
} from "@/modules/learning/entry/EntryPage";

export interface LearningResourcePageProps extends EntryPageProps {
	/** A link without content to the item, at the place that the resource names. */
	placeLink: (place: LearningPlace) => ReactElement;
}

/** The site of an https address. Nothing else becomes a link. */
function siteOf(address: string | null) {
	const url = address === null ? null : URL.parse(address);
	return url?.protocol === "https:"
		? { href: url.href, name: url.hostname.replace(/^www\./u, "") }
		: undefined;
}

/** Where the words of a resource are, if they are not on its own page. */
export function ResourceSource({
	entry,
	placeLink,
}: Pick<LearningResourcePageProps, "placeLink"> & { entry: LearningEntry }) {
	if (entry.source === "WEB") {
		const site = siteOf(entry.webAddress);
		return site === undefined ? null : (
			<div>
				<Button render={<a href={site.href} target="_blank" rel="noopener noreferrer" />}>
					Read it on {site.name}
					<OutboundMark />
				</Button>
			</div>
		);
	}
	if (entry.source !== "ITEM") {
		return null;
	}
	return entry.place === null ? (
		<p className="text-sm text-muted-foreground">
			{entry.placeHidden
				? "This is in work that you can’t open."
				: "The work that this was in is gone."}
		</p>
	) : (
		<div>
			<Button render={placeLink(entry.place)}>See it in the work</Button>
		</div>
	);
}

/** One practice, guide, example or case: its page, or the way to where its words are. */
export function LearningResourcePage({
	back,
	state,
	entryLink,
	placeLink,
	evidence,
}: LearningResourcePageProps) {
	return (
		<EntryPageFrame
			back={back}
			state={state}
			status={({ type }) => {
				const Icon = typeIcon(type);
				return (
					<span className="inline-flex items-center gap-1 text-sm text-muted-foreground">
						<Icon aria-hidden className="size-3.5" />
						{typeName(type)}
					</span>
				);
			}}
		>
			{(entry) => (
				<>
					<ResourceSource entry={entry} placeLink={placeLink} />
					<EntryText entry={entry} />
					<WhatHelps entry={entry} entryLink={entryLink} />
					{evidence}
					<HelpsWith entry={entry} entryLink={entryLink} />
				</>
			)}
		</EntryPageFrame>
	);
}
