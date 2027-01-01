import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { getFigmaFileOptions } from "@/api/@tanstack/react-query.gen";
import type { FigmaFilePage } from "@/api/types.gen";
import { Toggle } from "@/components/ui/toggle";
import type { ItemParts } from "@/domain/integrations/contract/define-integration";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { FileContent } from "./FileContent";

interface Props extends ItemParts {
	path: { workspaceSlug: string; itemId: string };
	file: FigmaFilePage;
	node?: string;
	version?: string;
}

export function FilePage({
	file,
	path,
	node,
	version,
	partLink,
	reference,
	open,
	review,
	links,
	level,
}: Props) {
	const [tab, setTab] = useState<"design" | "comments" | "versions">("design");
	const [before, setBefore] = useState<string[]>([]);
	const design = node === undefined ? "pages" : "frame";
	const part = tab === "design" ? design : tab;
	const labels = {
		design: node === undefined ? "Pages" : "Frame",
		comments: "File comments",
		versions: "Versions",
	};
	const initial = part === "pages";
	const cursor = part === "versions" ? before.at(-1) : undefined;
	const options = getFigmaFileOptions({
		path,
		query: {
			part,
			member: part === "frame" ? node : cursor,
			version: part === "frame" ? (version ?? file.work.revision) : undefined,
		},
	});
	const query = useQuery({ ...options, enabled: !initial, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const Heading = level === 2 ? "h1" : "h2";
	const parts =
		version !== undefined && version !== file.work.revision ? query.data?.parts : file.parts;
	const label =
		node === undefined
			? reference.title
			: (parts?.find((entry) => entry.place === node)?.content.trim() ?? `Frame ${node}`);
	const suffix = version === undefined ? "" : `@${version}`;
	return (
		<article className="grid min-w-0 gap-5">
			<header className="grid min-w-0 gap-2">
				<Heading className="text-xl font-semibold wrap-anywhere">{label}</Heading>
				{open}
			</header>
			<div className="flex flex-wrap gap-1" role="group" aria-label="File details">
				{(["design", "comments", "versions"] as const).map((value) => (
					<Toggle
						size="sm"
						key={value}
						pressed={tab === value}
						onPressedChange={() => setTab(value)}
					>
						{labels[value]}
					</Toggle>
				))}
			</div>
			<FileContent
				history={
					part === "versions"
						? {
								before,
								onEarlier: (id) => setBefore([...before, id]),
								onNewer: () => setBefore(before.slice(0, -1)),
							}
						: undefined
				}
				partLink={partLink && ((place) => partLink(`frame:${place}${suffix}`))}
				state={
					initial
						? { status: "ready", parts: file.parts, gap: file.gap }
						: panelState(query, (page) => ({
								status: "ready" as const,
								parts: page.parts,
								image: page.image,
								gap: page.gap,
							}))
				}
			/>
			{review}
			{links}
		</article>
	);
}
