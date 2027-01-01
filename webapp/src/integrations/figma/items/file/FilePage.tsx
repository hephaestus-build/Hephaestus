import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { getFigmaFileOptions } from "@/api/@tanstack/react-query.gen";
import type { FigmaFilePage } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import type { ItemParts } from "@/integrations/define-integration";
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
	const part = tab === "design" ? (node ? "frame" : "pages") : tab;
	const initial = part === "pages";
	const options = getFigmaFileOptions({
		path,
		query: {
			part,
			member: part === "frame" ? node : undefined,
			version: part === "frame" ? (version ?? file.work.revision) : undefined,
		},
	});
	const query = useQuery({ ...options, enabled: !initial, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const Heading = level === 2 ? "h1" : "h2";
	const label =
		node && version && version !== file.work.revision
			? (query.data?.parts.find((entry) => entry.place === node)?.content.trim() ?? "Frame " + node)
			: node
				? (file.parts.find((entry) => entry.place === node)?.content.trim() ?? `Frame ${node}`)
				: reference.title;
	return (
		<article className="grid min-w-0 gap-5">
			<header className="grid min-w-0 gap-2">
				<Heading className="text-xl font-semibold wrap-anywhere">{label}</Heading>
				{open}
			</header>
			<div className="flex flex-wrap gap-1" role="group" aria-label="File details">
				{(["design", "comments", "versions"] as const).map((value) => (
					<Button
						type="button"
						size="sm"
						key={value}
						aria-pressed={tab === value}
						variant={tab === value ? "secondary" : "ghost"}
						onClick={() => setTab(value)}
					>
						{value === "design"
							? node
								? "Frame"
								: "Pages"
							: value === "comments"
								? "File comments"
								: "Versions"}
					</Button>
				))}
			</div>
			<FileContent
				partLink={
					partLink && ((place) => partLink("frame:" + place + (version ? "@" + version : "")))
				}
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
