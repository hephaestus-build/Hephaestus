import { fuzzyScore } from "@ui-sdk/core/text-match";
import { ArrowUpRightIcon, RotateCcwIcon, SearchIcon } from "lucide-react";
import { type ReactNode, useState } from "react";

import { Button } from "@/components/ui/button";
import {
	InputGroup,
	InputGroupInput,
	InputGroupAddon,
	InputGroupClear,
} from "@/components/ui/input-group";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Toggle } from "@/components/ui/toggle";
import { ReviewFrame } from "./ReviewFrame";

import styles from "./Catalog.module.css";

export interface CatalogPart {
	id: string;
	name: string;
	href: string;
	hint?: string;
	/** Both themes can mount together. Use useId for relationships inside a sample. */
	sample: ReactNode;
	wide?: boolean;
	exports?: readonly string[];
}

export interface CatalogGroup {
	name: string;
	hint: string;
	parts: readonly CatalogPart[];
}

interface CatalogProps {
	groups: readonly CatalogGroup[];
	compareByDefault?: boolean;
	header?: ReactNode;
	searchLabel?: string;
}

const allGroups = "All groups";

function compact(value: string) {
	return value.toLowerCase().replaceAll(/[\s_-]/gu, "");
}

/** Search live examples by task, name, reference or exported component. */
export function Catalog({
	groups,
	compareByDefault = false,
	header,
	searchLabel = "Find an example",
}: CatalogProps) {
	const categories = [allGroups, ...groups.map(({ name }) => name)].map((label) => ({
		label,
		value: label,
	}));
	const [query, setQuery] = useState("");
	const [category, setCategory] = useState(allGroups);
	const [compare, setCompare] = useState(compareByDefault);
	const [rtl, setRtl] = useState(false);
	const [revision, setRevision] = useState(0);
	const term = query.trim().toLowerCase();
	const symbol = compact(term);
	const visible = groups
		.filter((group) => category === allGroups || category === group.name)
		.map(({ name, hint, parts }) => {
			const byTask = `${name} ${hint}`.toLowerCase().includes(term);
			const matches = parts
				.map((part) => {
					const match =
						symbol.length >= 3 && !compact(part.name).includes(symbol)
							? part.exports?.find((exported) => compact(exported).startsWith(symbol))
							: undefined;
					const score = compact(part.id) === symbol ? 2 : fuzzyScore(part.name, term);
					return { part, match, score };
				})
				.filter(
					({ part, score, match }) =>
						byTask ||
						match !== undefined ||
						score > 0 ||
						(part.hint?.toLowerCase().includes(term) ?? false),
				)
				.sort((a, b) => b.score - a.score);
			return { name, hint, parts: matches, rank: matches[0]?.score ?? 0 };
		})
		.filter(({ parts }) => parts.length > 0)
		.sort((a, b) => b.rank - a.rank);
	const count = visible.reduce((total, group) => total + group.parts.length, 0);
	return (
		<div className={styles.library}>
			{header}
			<div className={styles.tools}>
				<div className="min-w-0 flex-auto">
					<InputGroup aria-label="Example search">
						<InputGroupAddon>
							<SearchIcon aria-hidden />
						</InputGroupAddon>
						<InputGroupInput
							type="search"
							aria-label={searchLabel}
							placeholder="Name, task or ID"
							value={query}
							onValueChange={setQuery}
						/>
						<InputGroupClear aria-label="Clear search" />
						<InputGroupAddon align="inline-end">
							<span aria-live="polite" className="tabular-nums">
								{count}
								<span className="sr-only"> {count === 1 ? "example" : "examples"}</span>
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
					onValueChange={(next) => setCategory(next ?? allGroups)}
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
					<section key={name} data-catalog-group>
						<header className="mb-4 flex flex-wrap items-baseline gap-x-3 gap-y-1">
							<h2 className="text-xl type-display">{name}</h2>
							<p className="text-sm text-muted-foreground">{hint}</p>
						</header>
						<div className={compare ? styles.pairs : styles.grid}>
							{parts.map(
								({ part: { name: label, href, hint: advice, sample, id, wide }, match }) => (
									<div key={id} className={styles.tile} data-wide={wide}>
										<h3 className="text-sm font-medium">
											<a target="_top" href={href} className={styles.link}>
												<span className="flex min-w-0 flex-wrap items-baseline gap-x-2 wrap-anywhere">
													<span>{label}</span>
													{match !== undefined && (
														<code className="text-xs text-muted-foreground">{match}</code>
													)}
												</span>
												<ArrowUpRightIcon aria-hidden className="size-4" />
											</a>
										</h3>
										{advice !== undefined && (
											<p className="px-4 pt-3 text-sm wrap-anywhere text-muted-foreground">
												{advice}
											</p>
										)}
										{compare ? (
											<div className="p-3">
												<ReviewFrame id={id} label={label}>
													<div dir={rtl ? "rtl" : "ltr"} className={styles.sample}>
														{sample}
													</div>
												</ReviewFrame>
											</div>
										) : (
											<>
												<div dir={rtl ? "rtl" : "ltr"} className={styles.sample}>
													{sample}
												</div>
												<code className="rounded-b-xl bg-card px-4 pb-3 text-xs text-muted-foreground select-all">
													{id}
												</code>
											</>
										)}
									</div>
								),
							)}
						</div>
					</section>
				))}
				{visible.length === 0 && (
					<p role="status" className="py-6 text-sm">
						No matching examples. Try another name, task or ID.
					</p>
				)}
			</div>
		</div>
	);
}
