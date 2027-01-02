import type { ComponentProps } from "react";
import type { FigmaPart } from "@/api/types.gen";
import { Toggle } from "@/components/ui/toggle";
import type { ItemParts } from "@/domain/integrations/contract/define-integration";
import { FileContent } from "./FileContent";
import { nodeTitle } from "./node-title";

const TABS = ["design", "comments", "versions"] as const;
export type FileTab = (typeof TABS)[number];

export interface FilePageProps extends Pick<
	ItemParts,
	"partLink" | "reference" | "open" | "review" | "links" | "level"
> {
	/** The open frame. Without it, the page shows the whole file. */
	node?: string;
	version?: string;
	/** The nodes of the shown version, which name the open frame. */
	nodes?: readonly FigmaPart[];
	tab: FileTab;
	onTabChange: (tab: FileTab) => void;
	/** What the chosen tab shows. */
	state: ComponentProps<typeof FileContent>["state"];
}

export function FilePage({
	node,
	version,
	nodes,
	tab,
	onTabChange,
	state,
	partLink,
	reference,
	open,
	review,
	links,
	level,
}: FilePageProps) {
	const labels = {
		design: node === undefined ? "Pages" : "Frame",
		comments: "File comments",
		versions: "Versions",
	};
	const Heading = level === 2 ? "h1" : "h2";
	const label = node === undefined ? reference.title : nodeTitle(nodes, node);
	const suffix = version === undefined ? "" : `@${version}`;
	return (
		<article className="grid min-w-0 gap-5">
			<header className="grid min-w-0 gap-2">
				<Heading className="text-xl font-semibold wrap-anywhere">{label}</Heading>
				{open}
			</header>
			<div className="flex flex-wrap gap-1" role="group" aria-label="File details">
				{TABS.map((value) => (
					<Toggle
						size="sm"
						key={value}
						pressed={tab === value}
						onPressedChange={() => onTabChange(value)}
					>
						{labels[value]}
					</Toggle>
				))}
			</div>
			<FileContent
				partLink={partLink && ((key) => partLink(`frame:${key}${suffix}`))}
				state={state}
			/>
			{review}
			{links}
		</article>
	);
}
