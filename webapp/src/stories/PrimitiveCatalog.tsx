import { fuzzyScore } from "@ui-sdk/core/text-match";
import { ArrowUpRightIcon, RotateCcwIcon, SearchIcon } from "lucide-react";
import { useState } from "react";

import { Button } from "@/components/ui/button";
import {
	InputGroup,
	InputGroupInput,
	InputGroupAddon,
	InputGroupClear,
} from "@/components/ui/input-group";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Toggle } from "@/components/ui/toggle";
import { GuideHeader } from "@/stories/GuideHeader";
import { reviewIds } from "./review-ids";
import { ReviewFrame } from "./ReviewFrame";

import { previews } from "./PrimitivePreviews";
import styles from "./PrimitiveCatalog.module.css";

import { groups } from "./primitive-groups";
import { primitiveDocs, primitiveFile } from "./story-groups";

const categories = ["All components", ...groups.map(({ name }) => name)].map((label) => ({
	label,
	value: label,
}));

/** The live library. Activate a control in place or open its heading for the complete examples. */
export function PrimitiveCatalog({ exportsByFile }: { exportsByFile?: Record<string, string[]> }) {
	const [query, setQuery] = useState("");
	const [category, setCategory] = useState("All components");
	const [compare, setCompare] = useState(false);
	const [rtl, setRtl] = useState(false);
	const [revision, setRevision] = useState(0);
	const term = query.trim().toLowerCase();
	const symbol = term.replaceAll(/[\s_-]/gu, "");
	const visible = groups
		.filter((group) => category === "All components" || category === group.name)
		.map(({ name, hint, parts }) => {
			const byTask = `${name} ${hint}`.toLowerCase().includes(term);
			const matches = parts
				.map((part) => {
					const match =
						symbol.length >= 3 && !part.toLowerCase().replaceAll(" ", "").includes(symbol)
							? exportsByFile?.[primitiveFile(part)]?.find((exported) =>
									exported.toLowerCase().startsWith(symbol),
								)
							: undefined;
					const id = reviewIds[primitiveFile(part)];
					const reference = id?.toLowerCase().replace("-", "") === symbol;
					return { part, id, match, score: reference ? 2 : fuzzyScore(part, term) };
				})
				.filter(({ score, match }) => byTask || match !== undefined || score > 0)
				.sort((a, b) => b.score - a.score);
			return { name, hint, parts: matches, rank: matches[0]?.score ?? 0 };
		})
		.filter(({ parts }) => parts.length > 0)
		.sort((a, b) => b.rank - a.rank);
	const count = visible.reduce((total, group) => total + group.parts.length, 0);
	return (
		<div className={styles.library}>
			<GuideHeader page="library" />
			<div className={styles.tools}>
				<div className="min-w-0 flex-auto">
					<InputGroup aria-label="Component search">
						<InputGroupAddon>
							<SearchIcon aria-hidden />
						</InputGroupAddon>
						<InputGroupInput
							type="search"
							aria-label="Find a primitive"
							placeholder="Name, task or ID"
							value={query}
							onValueChange={setQuery}
						/>
						<InputGroupClear aria-label="Clear search" />
						<InputGroupAddon align="inline-end">
							<span aria-live="polite" className="tabular-nums">
								{count}
								<span className="sr-only"> components</span>
							</span>
						</InputGroupAddon>
					</InputGroup>
				</div>
				<Button
					variant="ghost"
					size="icon"
					aria-label="Reset previews"
					title="Reset previews"
					onClick={() => setRevision(revision + 1)}
				>
					<RotateCcwIcon aria-hidden />
				</Button>
				<Select
					items={categories}
					value={category}
					onValueChange={(next) => setCategory(next ?? "All components")}
				>
					<SelectTrigger aria-label="Component group">
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Component group" />
				</Select>
				<Toggle pressed={compare} onPressedChange={setCompare} variant="outline">
					Compare themes
				</Toggle>
				<Toggle
					pressed={rtl}
					onPressedChange={setRtl}
					aria-label="RTL previews"
					title="Right-to-left previews"
					variant="outline"
				>
					RTL
				</Toggle>
			</div>
			<div key={revision} className="space-y-10">
				{visible.map(({ name, hint, parts }) => (
					<section key={name}>
						<header className="mb-4 flex flex-wrap items-baseline gap-x-3 gap-y-1">
							<h2 className="text-xl type-display">{name}</h2>
							<p className="text-sm text-muted-foreground">{hint}</p>
						</header>
						<div className={compare ? styles.pairs : styles.grid}>
							{parts.map(({ part, id, match }) => (
								<div key={part} className={styles.tile}>
									<h3 className="text-sm font-medium">
										<a
											target="_top"
											href={primitiveDocs(primitiveFile(part))}
											className={styles.link}
										>
											<span className="flex min-w-0 flex-wrap items-baseline gap-x-2 wrap-anywhere">
												<span>{part}</span>
												{match !== undefined && (
													<code className="text-xs text-muted-foreground">{match}</code>
												)}
											</span>
											<ArrowUpRightIcon aria-hidden className="size-4" />
										</a>
									</h3>
									{compare && id !== undefined ? (
										<div className="p-3">
											<ReviewFrame id={id} label={part}>
												<div dir={rtl ? "rtl" : "ltr"} className={styles.sample}>
													{previews[part]}
												</div>
											</ReviewFrame>
										</div>
									) : (
										<>
											<div dir={rtl ? "rtl" : "ltr"} className={styles.sample}>
												{previews[part]}
											</div>
											<code className="px-4 pb-3 text-xs text-muted-foreground select-all">
												{id}
											</code>
										</>
									)}
								</div>
							))}
						</div>
					</section>
				))}
				{visible.length === 0 && (
					<p role="status" className="py-6 text-sm">
						No matching controls. Try “menu” or “progress”.
					</p>
				)}
			</div>
		</div>
	);
}
