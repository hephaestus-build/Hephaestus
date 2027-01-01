import { cn } from "cn";
import { useState } from "react";
import type { Piece, Register } from "@/domain/integrations/contract/define-integration";
import { Button } from "@/integrations/gitlab/components/Button";
import { Link } from "@/integrations/gitlab/components/Link";
import { Search } from "@/integrations/gitlab/components/Search";
import { Skeleton } from "@/integrations/gitlab/components/Skeleton";
import { Spinner } from "@/integrations/gitlab/components/Spinner";
import { board } from "./board";
import { example, piece, sources, type Id } from "./catalog";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

function CounterDemo() {
	const [count, setCount] = useState(0);
	return (
		<div className={css.row}>
			<Button variant="confirm" onClick={() => setCount(count + 1)}>
				Add example
			</Button>
			<Button onClick={() => setCount(0)}>Reset</Button>
			<output>{count}</output>
		</div>
	);
}
function SearchDemo() {
	const [query, setQuery] = useState("");
	const items = ["Merge requests", "Issues", "Pipelines"].filter((name) =>
		name.toLowerCase().includes(query.trim().toLowerCase()),
	);
	return (
		<div className={css.stack}>
			<Search value={query} onChange={setQuery} label="Find a section" />
			<output>{items.length === 0 ? "No matching sections" : items.join(" · ")}</output>
		</div>
	);
}

const controls = [
	piece("brand", "GL-244", "Button", sources.button, example, () => <CounterDemo />),
	piece("brand", "GL-245", "Link", sources.link, example, () => (
		<Link href={sources.review}>Read about merge request reviews</Link>
	)),
	piece("brand", "GL-246", "Search", sources.search, example, () => <SearchDemo />),
	piece("brand", "GL-247", "Spinner", sources.spinner, example, () => (
		<Spinner label="Checking merge request" />
	)),
	piece("brand", "GL-248", "Skeleton loader", sources.skeleton, example, () => (
		<Skeleton label="Loading project" />
	)),
];
const samples = new Map([...board.pieces, ...controls].map((part) => [part.id, part]));
export function specimen(id: Id): Piece {
	const item = samples.get(id);
	if (!item) {
		throw new Error(`Missing GitLab example ${id}`);
	}
	return item;
}

export function GuideSample({ id, register = "native" }: { id: Id; register?: Register }) {
	const sample = specimen(id);
	return (
		<div className={cn(css.base, css.stack)}>
			<div>{sample.render(register)}</div>
			<div className={css.subtle}>
				{id} · <Link href={sample.source}>Source for {sample.label}</Link>
			</div>
		</div>
	);
}
