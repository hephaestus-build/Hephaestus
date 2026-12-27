import { fuzzyScore } from "@ui-sdk/core/text-match";
import { ArrowUpRightIcon, RotateCcwIcon, SearchIcon } from "lucide-react";
import { useState } from "react";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Button } from "@/components/ui/button";
import {
	InputGroup,
	InputGroupInput,
	InputGroupAddon,
	InputGroupClear,
} from "@/components/ui/input-group";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Toggle } from "@/components/ui/toggle";

import { previews } from "./PrimitivePreviews";
import styles from "./PrimitiveCatalog.module.css";

import { groups, primitiveId } from "./primitive-groups";

const categories = ["All components", ...groups.map(({ name }) => name)].map((label) => ({
	label,
	value: label,
}));

/** The live library. Activate a control in place or open its heading for the complete examples. */
export function PrimitiveCatalog() {
	const [query, setQuery] = useState("");
	const [category, setCategory] = useState("All components");
	const [rtl, setRtl] = useState(false);
	const [revision, setRevision] = useState(0);
	const term = query.trim().toLowerCase();
	const visible = groups
		.filter((group) => category === "All components" || category === group.name)
		.map(({ name, hint, parts }) => {
			const byTask = `${name} ${hint}`.toLowerCase().includes(term);
			const matches = parts
				.map((part) => ({ part, score: fuzzyScore(part, term) }))
				.filter(({ score }) => byTask || score > 0)
				.sort((a, b) => b.score - a.score);
			return { name, hint, parts: matches.map(({ part }) => part), rank: matches[0]?.score ?? 0 };
		})
		.filter(({ parts }) => parts.length > 0)
		.sort((a, b) => b.rank - a.rank);
	const count = visible.reduce((total, group) => total + group.parts.length, 0);
	return (
		<div className={styles.library}>
			<header className="flex flex-wrap items-center justify-between gap-4">
				<div className="flex min-w-0 items-center gap-3">
					<HephaestusMark size={44} />
					<div>
						<p className="text-sm font-medium text-muted-foreground">Hephaestus</p>
						<h1 className="type-display text-2xl leading-tight sm:text-4xl">Component library</h1>
					</div>
				</div>
				<a
					target="_top"
					href="./?path=/docs/design-system-foundations--docs"
					className={styles.guide}
				>
					Foundations
					<ArrowUpRightIcon aria-hidden className="size-4" />
				</a>
			</header>
			<div className={styles.tools}>
				<div className="min-w-0 flex-auto">
					<InputGroup aria-label="Component search">
						<InputGroupAddon>
							<SearchIcon aria-hidden />
						</InputGroupAddon>
						<InputGroupInput
							type="search"
							aria-label="Find a primitive"
							placeholder="Search by name or task"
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
				<Select
					items={categories}
					value={category}
					onValueChange={(next) => setCategory(next ?? "All components")}
				>
					<SelectTrigger aria-label="Component group">
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Component group">
						{categories.map(({ label, value }) => (
							<SelectItem key={value} value={value}>
								{label}
							</SelectItem>
						))}
					</SelectContent>
				</Select>
				<Toggle
					pressed={rtl}
					onPressedChange={setRtl}
					aria-label="RTL previews"
					title="Right-to-left previews"
					variant="outline"
				>
					RTL
				</Toggle>
				<Button
					variant="ghost"
					size="icon"
					aria-label="Reset previews"
					title="Reset previews"
					onClick={() => setRevision(revision + 1)}
				>
					<RotateCcwIcon aria-hidden />
				</Button>
			</div>
			<div key={revision} className="space-y-10">
				{visible.map(({ name, hint, parts }) => (
					<section key={name}>
						<header className="mb-4 flex flex-wrap items-baseline gap-x-3 gap-y-1">
							<h2 className="type-display text-xl">{name}</h2>
							<p className="text-sm text-muted-foreground">{hint}</p>
						</header>
						<div className={styles.grid}>
							{parts.map((part) => (
								<div key={part} className={styles.tile}>
									<h3 className="text-sm font-medium">
										<a
											target="_top"
											href={`./?path=/docs/ui-${primitiveId(part)}--docs`}
											className={styles.link}
										>
											{part}
											<ArrowUpRightIcon aria-hidden className="size-4" />
										</a>
									</h3>
									{/* The color picker reads the gradient direction when it mounts. */}
									<div
										key={part === "Color Picker" ? String(rtl) : part}
										dir={rtl ? "rtl" : "ltr"}
										className={styles.sample}
									>
										{previews[part]}
									</div>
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
